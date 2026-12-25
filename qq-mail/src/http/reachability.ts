import { connect, type ConnectionOptions } from 'node:tls';
import type { MailPool } from '../mail/client.ts';

interface Wait {
  /** 建立加密连接最多等多久。 */
  connect: number;
  /** 然后等欢迎语最多等多久。 */
  greeting: number;
  /** 一个域名有几个地址时，每个最多等多久。不写就和真正连接时一样。 */
  address?: number;
}

/** 和真正连接时一样。 */
const PATIENT: Wait = { connect: 12_000, greeting: 10_000 };
/** 有别的机器可以接手时，不用等那么久：连得上的机器半秒以内就有回应，这些时间够丢了一个包、换另一个地址再试。 */
export const QUICK: Wait = { connect: 1_500, greeting: 3_000, address: 700 };

/** 从这台机器能不能连上邮件服务器。只建立加密连接、读一句欢迎语，不登录。试了哪些地址、卡在哪一步都写进日志。 */
export class Reachability {
  private readonly pool: MailPool;
  private readonly imapWait: Wait;
  /** 每台收信服务器上次检查的结果。 */
  private readonly last = new Map<string, { at: number; result: Promise<boolean>; able: boolean | null }>();
  private shown: { until: number; result: Promise<{ imap: boolean; smtp: boolean }> } | null = null;

  constructor(pool: MailPool, imapWait = PATIENT) {
    this.pool = pool;
    this.imapWait = imapWait;
  }

  /**
   * 能不能连上这个邮箱后缀的收信服务器，不写后缀就是默认的那台。「能」的结果记一分钟，「不能」的记多久由 no 决定。
   * 真正连接时失败过，就重新检查。
   */
  imap({ domain, no = 5 * 60_000 }: { domain?: string | undefined; no?: number } = {}): Promise<boolean> {
    const { imapHost, imapPort } = this.pool.endpoints(domain && `@${domain}`);
    const known = this.last.get(imapHost);
    if (known && Date.now() - known.at < (known.able === false ? no : 60_000) && this.pool.unreachableAt < known.at) return known.result;
    const { address } = this.imapWait;
    const result = this.greets(imapHost, imapPort, /^\* OK/i, { ...this.pool.imapTls, ...(address ? { autoSelectFamilyAttemptTimeout: address } : {}) }, this.imapWait);
    const last = { at: Date.now(), result, able: null as boolean | null };
    void result.then((able) => (last.able = able));
    this.last.set(imapHost, last);
    return result;
  }

  /** 不再用记着的结果，下次重新检查。 */
  forget(): void {
    this.last.clear();
  }

  /** 给首页看的结果，缓存一分钟，避免被人反复刷。elsewhere：这台连不上收信服务器时，看别的机器能不能连上。 */
  status(elsewhere: () => Promise<boolean>): Promise<{ imap: boolean; smtp: boolean }> {
    if (this.shown && this.shown.until > Date.now()) return this.shown.result;
    const { smtpHost, smtpPort } = this.pool.endpoints();
    const result = Promise.all([
      this.imap({ no: 60_000 }).then(async (able) => able || (await elsewhere())),
      this.greets(smtpHost, smtpPort, /^220/, this.pool.tls, PATIENT),
    ]).then(([imap, smtp]) => ({ imap, smtp }));
    this.shown = { until: Date.now() + 60_000, result };
    return result;
  }

  private greets(host: string, port: number, expected: RegExp, options: ConnectionOptions | undefined, wait: Wait): Promise<boolean> {
    return new Promise((resolve) => {
      const socket = connect({ host, port, servername: host, ...options });
      const started = Date.now();
      const tried = new Map<string, string>();
      let step = 'tcp connect';
      let text = '';
      let timer: NodeJS.Timeout;
      const finish = (problem?: string): void => {
        clearTimeout(timer);
        // 收尾时的 close 不算新的问题
        socket.removeAllListeners('close');
        socket.destroy();
        const details = `tried: ${[...tried].map(([address, result]) => `${address} ${result}`).join(', ') || 'no address'}; ${Date.now() - started} ms`;
        if (problem) console.warn(`unreachable: ${host}:${port} at ${step} (${problem}), ${details}`);
        else console.info(`reachable: ${host}:${port}, ${details}`);
        resolve(!problem);
      };
      const waitFor = (ms: number): void => {
        clearTimeout(timer);
        timer = setTimeout(() => finish('no answer'), ms);
      };
      waitFor(wait.connect);
      socket.on('connectionAttempt', (address) => tried.set(address, 'no answer'));
      socket.on('connectionAttemptFailed', (address, _port, _family, error: NodeJS.ErrnoException) => tried.set(address, error.code ?? error.name));
      socket.on('connect', () => {
        if (socket.remoteAddress) tried.set(socket.remoteAddress, 'connected');
        step = 'tls handshake';
      });
      socket.on('secureConnect', () => {
        step = 'greeting';
        waitFor(wait.greeting);
      });
      socket.on('error', (error: NodeJS.ErrnoException) => finish(error.code ?? error.name));
      socket.on('close', () => finish('closed'));
      socket.on('data', (chunk: Buffer) => {
        text += chunk.toString('latin1');
        if (text.length > 4 || text.includes('\n')) finish(expected.test(text) ? undefined : 'unexpected answer');
      });
    });
  }
}
