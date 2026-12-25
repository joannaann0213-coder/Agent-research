import { createHash } from 'node:crypto';
import type { ConnectionOptions } from 'node:tls';
import { ImapFlow, type MailboxObject } from 'imapflow';
import { LIMITS, type MailEndpoints, VERSION } from '../constants.ts';
import { cleanServerText, errorTag, MailError } from '../errors.ts';
import { type Owner, type Provider, QQ } from '../providers.ts';

/** 一个已经授权的邮箱。授权码只在内存里用，不写日志、不落盘。 */
export interface MailAccount {
  address: string;
  authCode: string;
  displayName: string;
  timeZone: string;
}

const MAX_CONNECTIONS_PER_ACCOUNT = 2;
const MAX_CONNECTIONS = 200;
const IDLE_CLOSE_MS = 50_000;
const HEALTH_CHECK_AFTER_MS = 10_000;
const HEALTH_CHECK_TIMEOUT_MS = 4_000;
const WAIT_FOR_CONNECTION_MS = 20_000;
/** 很快就断开的才换一个连接重来。等了很久才断的，再等一遍就超过 Claude 愿意等的时间了。 */
const RETRY_WITHIN_MS = 15_000;
/** 登录失败后短时间内不再用同一个授权码去试，免得账号被限制登录。 */
const AUTH_FAILURE_MEMORY_MS = 30_000;

interface Entry {
  client: ImapFlow;
  key: string;
  lastUsed: number;
  timer: NodeJS.Timeout | null;
}

interface Slot {
  open: number;
  idle: Entry[];
  waiters: (() => void)[];
}

export interface PoolOptions {
  provider: Provider;
  /** 换掉官方的服务器地址，只给部署者和测试用。 */
  endpoints?: Partial<MailEndpoints>;
  tls?: ConnectionOptions;
  /** 连不上服务器时给用户的建议。默认是检查网络。 */
  networkAdvice?: string | undefined;
}

const CHECK_NETWORK = '请检查网络，稍后再试。';

const owners = new WeakMap<ImapFlow, Owner>();

/** 这个连接通往哪个邮箱。测试里自己建的连接没有登记，都当作 QQ 邮箱。 */
export const ownerOf = (client: ImapFlow): Owner => owners.get(client) ?? { provider: QQ, address: '' };
export const providerOf = (client: ImapFlow): Provider => ownerOf(client).provider;

/**
 * 一家邮箱的 IMAP 连接池。邮箱会限制频繁登录，所以同一个账号的连续操作共用连接；
 * 每个连接同一时间只给一次调用使用。
 */
export class MailPool {
  readonly provider: Provider;
  readonly tls: ConnectionOptions | undefined;
  readonly networkAdvice: string;
  /** 上次连不上收信服务器是什么时候。 */
  unreachableAt = 0;
  private readonly overrides: Partial<MailEndpoints>;
  private readonly slots = new Map<string, Slot>();
  private readonly failures = new Map<string, { error: MailError; until: number }>();
  private total = 0;

  constructor(options: PoolOptions) {
    this.provider = options.provider;
    this.overrides = options.endpoints ?? {};
    this.tls = options.tls;
    this.networkAdvice = options.networkAdvice ?? CHECK_NETWORK;
  }

  /** 和收信服务器建立加密连接时的设置。检查能不能连上时也用它，结果才和真正连接时一样。 */
  get imapTls(): ConnectionOptions {
    return { ...this.provider.network, ...this.tls };
  }

  /** 这个地址用哪台服务器；不写地址就是默认后缀的。只从官方名单里查，不拿外面来的内容拼，免得把授权码发去别处。 */
  endpoints(address?: string): MailEndpoints {
    const { servers, onlyThese } = this.provider;
    const official = address === undefined ? [...servers.values()][0] : servers.get(address.slice(address.lastIndexOf('@') + 1));
    if (!official) throw new MailError('invalid_input', onlyThese);
    return { imapHost: official.imap, imapPort: 993, smtpHost: official.smtp, smtpPort: 465, ...this.overrides };
  }

  /**
   * 借一个连接执行 action。旧连接可能已经被服务器断开：readOnly 的操作换一个连接重试；
   * 会改动邮箱的操作不重试，免得做两遍，所以动手前先确认旧连接还通。
   */
  async run<T>(account: MailAccount, options: { readOnly: boolean }, action: (client: ImapFlow) => Promise<T>): Promise<T> {
    for (;;) {
      const started = Date.now();
      const { entry, reused } = await this.acquire(account, { check: !options.readOnly });
      try {
        const result = await action(entry.client);
        this.release(entry);
        return result;
      } catch (error) {
        if (entry.client.usable && !isConnectionLost(error)) {
          this.release(entry);
          throw toMailError(error, this);
        }
        this.discard(entry);
        if (options.readOnly && reused && isConnectionLost(error) && Date.now() - started < RETRY_WITHIN_MS) continue;
        throw toMailError(error, this);
      }
    }
  }

  /** 授权页用：新建连接登录一次，确认授权码有效。163 可能放行登录却不让打开收件箱，所以要打开试试。 */
  async verify(account: MailAccount): Promise<void> {
    const client = await this.connect(account);
    this.failures.delete(keyOf(account));
    try {
      await openFolder(client, 'INBOX', { readOnly: true });
    } catch (error) {
      throw toMailError(error, this);
    } finally {
      await quietLogout(client);
    }
  }

  /** 关闭所有空闲连接（进程退出时）。 */
  async close(): Promise<void> {
    const entries = [...this.slots.values()].flatMap((slot) => slot.idle.splice(0));
    await Promise.all(
      entries.map(async (entry) => {
        if (entry.timer) clearTimeout(entry.timer);
        this.forget(entry);
        await quietLogout(entry.client);
      }),
    );
  }

  private slot(key: string): Slot {
    let slot = this.slots.get(key);
    if (!slot) {
      slot = { open: 0, idle: [], waiters: [] };
      this.slots.set(key, slot);
    }
    return slot;
  }

  private async acquire(account: MailAccount, options: { check: boolean }): Promise<{ entry: Entry; reused: boolean }> {
    const key = keyOf(account);
    const failure = this.failures.get(key);
    if (failure) {
      if (failure.until > Date.now()) throw failure.error;
      this.failures.delete(key);
    }

    const deadline = Date.now() + WAIT_FOR_CONNECTION_MS;
    for (;;) {
      const slot = this.slot(key);
      const entry = slot.idle.pop();
      if (entry) {
        if (entry.timer) clearTimeout(entry.timer);
        entry.timer = null;
        if (await isHealthy(entry, options.check)) return { entry, reused: true };
        this.discard(entry);
        continue;
      }
      if (slot.open < MAX_CONNECTIONS_PER_ACCOUNT) {
        this.makeRoom();
        slot.open++;
        this.total++;
        try {
          const client = await this.connect(account);
          return { entry: { client, key, lastUsed: Date.now(), timer: null }, reused: false };
        } catch (error) {
          this.closed(key);
          throw error;
        }
      }
      const remaining = deadline - Date.now();
      if (remaining <= 0) throw new MailError('timeout', '这个邮箱同时进行的操作太多，请稍后再试。');
      await waitForTurn(slot, remaining);
    }
  }

  private async connect(account: MailAccount): Promise<ImapFlow> {
    const { imapHost, imapPort } = this.endpoints(account.address);
    const client = new ImapFlow({
      host: imapHost,
      port: imapPort,
      secure: true,
      // QQ 和 163 都不支持 AUTHENTICATE 命令，明确使用 LOGIN
      auth: { user: account.address, pass: account.authCode, loginMethod: 'LOGIN' },
      clientInfo: { name: this.provider.id, version: VERSION, vendor: false, 'support-url': false },
      logger: false,
      disableAutoIdle: true,
      disableCompression: true,
      connectionTimeout: 12_000,
      greetingTimeout: 10_000,
      socketTimeout: 45_000,
      // 附件传输时用 base64，比原文件大三分之一多，这里要留够
      maxLiteralSize: Math.ceil(LIMITS.saveMaxBytes * 1.5),
      maxResponseSize: Math.ceil(LIMITS.saveMaxBytes * 1.6),
      tls: this.imapTls,
    });
    owners.set(client, { provider: this.provider, address: account.address });
    // 不监听的话，空闲连接被服务器断开会让整个进程崩溃
    client.on('error', () => {});
    try {
      await client.connect();
      if (this.provider.identifyAfterLogin) await identify(client);
      return client;
    } catch (error) {
      client.close();
      const mapped = toMailError(error, this);
      if (mapped.code === 'unreachable') this.unreachableAt = Date.now();
      if (mapped.code === 'auth_failed') {
        if (this.failures.size > 1000) this.failures.clear();
        this.failures.set(keyOf(account), { error: mapped, until: Date.now() + AUTH_FAILURE_MEMORY_MS });
      }
      throw mapped;
    }
  }

  private release(entry: Entry): void {
    if (!entry.client.usable) {
      this.discard(entry);
      return;
    }
    entry.lastUsed = Date.now();
    entry.timer = setTimeout(() => {
      const slot = this.slots.get(entry.key);
      const index = slot?.idle.indexOf(entry) ?? -1;
      if (!slot || index === -1) return;
      slot.idle.splice(index, 1);
      this.forget(entry);
      void quietLogout(entry.client);
    }, IDLE_CLOSE_MS);
    entry.timer.unref();
    const slot = this.slot(entry.key);
    slot.idle.push(entry);
    slot.waiters.shift()?.();
  }

  private discard(entry: Entry): void {
    if (entry.timer) clearTimeout(entry.timer);
    entry.client.close();
    this.forget(entry);
  }

  private forget(entry: Entry): void {
    this.closed(entry.key);
  }

  private closed(key: string): void {
    this.total = Math.max(0, this.total - 1);
    const slot = this.slots.get(key);
    if (!slot) return;
    slot.open = Math.max(0, slot.open - 1);
    if (slot.waiters.length > 0) slot.waiters.shift()?.();
    else if (slot.open === 0) this.slots.delete(key);
  }

  /** 多人共用的服务器上，连接太多时先关掉闲得最久的。 */
  private makeRoom(): void {
    if (this.total < MAX_CONNECTIONS) return;
    let oldest: Entry | null = null;
    for (const slot of this.slots.values()) {
      for (const entry of slot.idle) if (!oldest || entry.lastUsed < oldest.lastUsed) oldest = entry;
    }
    if (!oldest) throw new MailError('unreachable', '服务器现在很忙，请稍后再试。');
    const slot = this.slots.get(oldest.key);
    slot?.idle.splice(slot.idle.indexOf(oldest), 1);
    this.discard(oldest);
  }
}

/**
 * 再报一次自己是什么程序（ID 命令）。163 要在登录以后收到它，才让打开文件夹，不然回答「Unsafe Login」；
 * 邮件库只在登录前报一次。这个入口没有写进它的类型说明里，升级时要留意。
 */
async function identify(client: ImapFlow): Promise<void> {
  await (client as unknown as { run: (command: 'ID', info: ImapFlow['clientInfo']) => Promise<unknown> }).run('ID', client.clientInfo);
}

function keyOf(account: MailAccount): string {
  return createHash('sha256').update(`${account.address}\0${account.authCode}`).digest('hex');
}

function waitForTurn(slot: Slot, timeout: number): Promise<void> {
  return new Promise((resolve) => {
    const wake = (): void => {
      clearTimeout(timer);
      resolve();
    };
    const timer = setTimeout(() => {
      const index = slot.waiters.indexOf(wake);
      if (index >= 0) slot.waiters.splice(index, 1);
      resolve();
    }, timeout);
    slot.waiters.push(wake);
  });
}

async function isHealthy(entry: Entry, always: boolean): Promise<boolean> {
  if (!entry.client.usable) return false;
  if (!always && Date.now() - entry.lastUsed < HEALTH_CHECK_AFTER_MS) return true;
  let timer: NodeJS.Timeout | undefined;
  try {
    await Promise.race([
      entry.client.noop(),
      new Promise((_, reject) => {
        timer = setTimeout(() => reject(new Error('health check timed out')), HEALTH_CHECK_TIMEOUT_MS);
      }),
    ]);
    return entry.client.usable;
  } catch {
    return false;
  } finally {
    clearTimeout(timer);
  }
}

async function quietLogout(client: ImapFlow): Promise<void> {
  let timer: NodeJS.Timeout | undefined;
  try {
    await Promise.race([
      client.logout(),
      new Promise((resolve) => {
        timer = setTimeout(resolve, 2_000);
      }),
    ]);
  } catch {
    // 对方先断开也算退出成功
  } finally {
    clearTimeout(timer);
    client.close();
  }
}

/** 重新打开文件夹。每次操作都重开，才能看到刚到的新邮件。 */
export async function openFolder(client: ImapFlow, path: string, options: { readOnly: boolean }): Promise<MailboxObject> {
  return await client.mailboxOpen(path, { readOnly: options.readOnly });
}

const LOST_CODES = new Set([
  'NoConnection', 'EConnectionClosed', 'StateLogout', 'ECONNRESET', 'EPIPE', 'ETIMEOUT', 'ERR_STREAM_WRITE_AFTER_END', 'ERR_STREAM_DESTROYED',
  'ResponseProcessingFailed', 'LiteralTooLarge', 'ResponseTooLarge', 'LineTooLarge', 'TooManyTokens',
]);
const UNREACHABLE_CODES = new Set([
  'ENOTFOUND', 'EAI_AGAIN', 'ECONNREFUSED', 'EHOSTUNREACH', 'ENETUNREACH', 'EACCES', 'CONNECT_TIMEOUT', 'GREETING_TIMEOUT', 'UPGRADE_TIMEOUT', 'ETIMEDOUT',
  'ClosedAfterConnectTLS', 'ClosedAfterConnectText', 'EPROTO', 'ESOCKET', 'ECONNECTION', 'EDNS', 'ETLS',
]);

interface ServerError {
  code?: string;
  message?: string;
  authenticationFailed?: boolean;
  responseText?: string;
  response?: unknown;
  mailboxMissing?: boolean;
  tlsFailed?: boolean;
}

function isConnectionLost(error: unknown): boolean {
  return LOST_CODES.has((error as ServerError | null)?.code ?? '');
}

/** 把底层错误翻译成用户看得懂、知道下一步该做什么的说法。 */
export function toMailError(error: unknown, { provider = QQ, networkAdvice = CHECK_NETWORK }: { provider?: Provider; networkAdvice?: string } = {}): MailError {
  if (error instanceof MailError) return error;
  const details = (error ?? {}) as ServerError;
  const code = details.code ?? '';
  // 没说原因的回答只有编号和「NO」，去掉以后就是空的
  const bare = typeof details.response === 'string' ? details.response.replace(/^\S+ (?:NO|BAD)\b/, '') : '';
  const serverText = cleanServerText(details.responseText ?? bare);
  if (details.authenticationFailed) return authFailed(provider, serverText, error);
  if (/unsafe login/i.test(serverText)) {
    return new MailError('rejected', `${provider.name}觉得这次登录不安全，没有放行。请用手机 App 或网页登录一次这个邮箱，看看有没有安全提醒，过一会儿再试。（服务器返回：${serverText}）`, { cause: error, serverText });
  }
  if (details.mailboxMissing) return new MailError('folder_not_found', '找不到这个文件夹，可能已经改名或删除。', { cause: error });
  if (code.startsWith('CERT_') || code.includes('CERT') || details.tlsFailed) {
    return new MailError('unreachable', `和邮件服务器建立加密连接失败（${cleanServerText(code || 'TLS', 60)}）。请检查网络、代理或杀毒软件的设置。`, { cause: error });
  }
  if (UNREACHABLE_CODES.has(code)) {
    return new MailError('unreachable', `连不上邮件服务器（${cleanServerText(code, 60)}）。${networkAdvice}`, { cause: error });
  }
  if (code === 'LiteralTooLarge' || code === 'ResponseTooLarge') {
    return new MailError('too_large', '这封邮件太大，读不了。请到网页版或手机 App 查看。', { cause: error });
  }
  if (LOST_CODES.has(code) || code === 'LockTimeout') {
    return new MailError('timeout', '和邮件服务器的连接中断了，请再试一次。', { cause: error });
  }
  if (serverText) return new MailError('mail_error', `邮件服务器没有完成这个操作：${serverText}`, { cause: error });
  return new MailError('mail_error', `这个操作没有完成，请再试一次。如果一直这样，请把这个代号告诉开发者：${VERSION} ${errorTag(error)}`, { cause: error });
}

export function authFailed(provider: Provider, serverText: string, cause?: unknown): MailError {
  return new MailError('auth_failed', `${provider.loginFailed}${serverText ? `（服务器返回：${serverText}）` : ''}`, { cause, serverText });
}
