import { connect, type Socket } from 'node:net';
import { createServer, type Server, type TLSSocket } from 'node:tls';
import type { TestCerts } from './certs.ts';

/**
 * 套在 Dovecot 前面的 TLS 代理，模仿 QQ 邮箱 IMAP 服务器的怪脾气：
 * - 不支持 AUTHENTICATE，只能用 LOGIN
 * - CAPABILITY 行尾多一个空格，能力列表也更短
 * - 按文字搜索（TEXT / SUBJECT / FROM……）不可靠，会把所有邮件都返回
 * - 往「已发送」里存副本时可能回答 Mail has saved by smtp!
 * - 登录失败时返回 QQ 的那段英文
 */
export interface QuirkOptions {
  /** 往「Sent Messages」APPEND 时，用这句话拒绝。QQ 已经自己存过时回答「Mail has saved by smtp!」。 */
  refuseSentCopy: string | null;
  /** 日期搜索也返回错误结果。 */
  brokenDateSearch: boolean;
  /** 模拟「禁止收信软件删信」：移动和删除命令返回成功但不生效。写文件夹名时只对那个文件夹这样。 */
  ignoreMoves: boolean | string;
  /** 服务器不支持 MOVE。 */
  noMove: boolean;
  /** 收到第几条命令后直接断开连接（测试重连）。 */
  dropAfterCommands: number | null;
  /** 服务器每次回答都慢这么多毫秒。 */
  delayMs: number;
  /**
   * 不把符合的命令交给后端，直接这样回答，比如「NO system busy」「OK done」（什么都不给）。
   * data 是先给出的内容，要自带「* 」；answer 写空就一直不回答。
   */
  intercept: { command: RegExp; answer: string; data?: string } | null;
  /** 改写服务器的回答，模拟意料之外的格式。 */
  rewrite: ((line: string) => string) | null;
}

export interface QuirkProxy {
  port: number;
  options: QuirkOptions;
  /** 收到过的命令（授权码已隐去），用来检查有没有发不该发的命令。 */
  commands: string[];
  logins: number;
  /** 立刻断开所有连接，模拟服务器超时关闭。 */
  dropAll(): void;
  stop(): Promise<void>;
}

const LOGIN_FAILED =
  'NO Login fail. Account is abnormal, service is not open, password is incorrect, login frequency limited, or system is busy. More information at https://help.mail.qq.com/detail/108/1023';
const UNRELIABLE_SEARCH = /^(\S+ (?:UID )?SEARCH)\b.*\b(?:TEXT|BODY|SUBJECT|FROM|TO|CC|HEADER)\b/i;
const DATE_SEARCH = /^(\S+ (?:UID )?SEARCH)\b.*\b(?:SINCE|BEFORE|ON|SENTSINCE|SENTBEFORE|SENTON)\b/i;

export async function startQuirkProxy(upstreamPort: number, certs: TestCerts): Promise<QuirkProxy> {
  const sockets = new Set<TLSSocket | Socket>();
  const proxy: QuirkProxy = {
    port: 0,
    options: { refuseSentCopy: null, brokenDateSearch: false, ignoreMoves: false, noMove: false, dropAfterCommands: null, delayMs: 0, intercept: null, rewrite: null },
    commands: [],
    logins: 0,
    dropAll: () => {
      for (const socket of sockets) socket.destroy();
      sockets.clear();
    },
    stop: async () => {
      proxy.dropAll();
      await new Promise((resolve) => server.close(resolve));
    },
  };

  const server: Server = createServer({ cert: certs.cert, key: certs.key }, (client) => {
    const upstream = connect(upstreamPort, '127.0.0.1');
    sockets.add(client);
    sockets.add(upstream);
    const end = (): void => {
      client.destroy();
      upstream.destroy();
      sockets.delete(client);
      sockets.delete(upstream);
    };
    for (const socket of [client, upstream]) {
      socket.on('error', end);
      socket.on('close', end);
    }

    const { options } = proxy;
    let count = 0;
    /** 正在吞掉的 APPEND：先假装同意接收，等内容传完再回答失败。 */
    let swallow: { tag: string; remaining: number; answer: string } | null = null;
    const loginTags = new Set<string>();
    let selected = '';

    const fromClient = new LineSplitter(
      (line) => {
        const tag = line.split(' ', 1)[0] ?? '';
        const command = line.slice(tag.length + 1);
        proxy.commands.push(/^LOGIN/i.test(command) ? 'LOGIN ***' : command);
        count++;
        if (options.dropAfterCommands !== null && count > options.dropAfterCommands) {
          options.dropAfterCommands = null;
          end();
          return null;
        }
        if (/^AUTHENTICATE/i.test(command)) {
          client.write(`${tag} BAD command not support\r\n`);
          return null;
        }
        if (/^LOGIN/i.test(command)) {
          proxy.logins++;
          loginTags.add(tag);
        }
        if (options.intercept?.command.test(command)) {
          const { answer, data } = options.intercept;
          if (answer) client.write(`${data ? `${data}\r\n` : ''}${tag} ${answer}\r\n`);
          return null;
        }
        if (options.refuseSentCopy && /^APPEND "?Sent Messages"?/i.test(command)) {
          const size = Number(/\{(\d+)\+?\}$/.exec(line)?.[1] ?? 0);
          swallow = { tag, remaining: size, answer: options.refuseSentCopy };
          client.write('+ Ready for literal data\r\n');
          return null;
        }
        selected = /^(?:SELECT|EXAMINE) "?([^"]+)"?/i.exec(command)?.[1] ?? selected;
        if ((options.ignoreMoves === true || options.ignoreMoves === selected) && /^(?:UID )?(?:MOVE|EXPUNGE)/i.test(command)) {
          client.write(`${tag} OK Completed\r\n`);
          return null;
        }
        const text = UNRELIABLE_SEARCH.exec(line) ?? (options.brokenDateSearch ? DATE_SEARCH.exec(line) : null);
        if (text) return `${text[1]} ALL`;
        return line;
      },
      (chunk) => upstream.write(chunk),
    );
    client.on('data', (data: Buffer) => {
      let rest = data;
      if (swallow) {
        const take = Math.min(swallow.remaining, rest.length);
        swallow.remaining -= take;
        rest = rest.subarray(take);
        if (swallow.remaining > 0) return;
        client.write(`${swallow.tag} NO ${swallow.answer}\r\n`);
        swallow = null;
        if (rest.length >= 2 && rest[0] === 0x0d) rest = rest.subarray(2);
        if (rest.length === 0) return;
      }
      fromClient.push(rest);
    });

    const fromServer = new LineSplitter(
      (line) => {
        const tag = line.split(' ', 1)[0] ?? '';
        if (loginTags.has(tag)) {
          loginTags.delete(tag);
          return / NO /.test(line) ? `${tag} ${LOGIN_FAILED}` : `${tag} OK Success login ok`;
        }
        if (/^\* CAPABILITY /i.test(line)) return `* CAPABILITY ${capability(options)} `;
        if (/^\* OK \[CAPABILITY/i.test(line)) return `* OK [CAPABILITY ${capability(options)}] QQMail XMIMAP4Server ready`;
        const answer = line.replace(/\[CAPABILITY [^\]]*\] ?/i, '');
        return options.rewrite ? options.rewrite(answer) : answer;
      },
      (chunk) => client.write(chunk),
    );
    upstream.on('data', (data: Buffer) => {
      if (options.delayMs > 0) setTimeout(() => fromServer.push(data), options.delayMs);
      else fromServer.push(data);
    });
  });

  await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', resolve));
  const address = server.address();
  proxy.port = typeof address === 'object' && address ? address.port : 0;
  return proxy;
}

function capability(options: QuirkOptions): string {
  return `IMAP4 IMAP4rev1 XLIST ${options.noMove ? '' : 'MOVE '}IDLE AUTH=LOGIN AUTH=PLAIN NAMESPACE CHILDREN ID UIDPLUS`;
}

/** 按行转发 IMAP 数据；遇到 {n} 字面量就把后面 n 个字节原样放行。 */
class LineSplitter {
  private buffer: Buffer = Buffer.alloc(0);
  private literal = 0;
  private continuing = false;
  private readonly onLine: (line: string) => string | null;
  private readonly forward: (chunk: Buffer) => void;

  constructor(onLine: (line: string) => string | null, forward: (chunk: Buffer) => void) {
    this.onLine = onLine;
    this.forward = forward;
  }

  push(data: Buffer): void {
    this.buffer = this.buffer.length ? Buffer.concat([this.buffer, data]) : data;
    while (this.buffer.length > 0) {
      if (this.literal > 0) {
        const chunk = this.buffer.subarray(0, this.literal);
        this.literal -= chunk.length;
        this.buffer = this.buffer.subarray(chunk.length);
        this.forward(chunk);
        continue;
      }
      const end = this.buffer.indexOf('\r\n');
      if (end === -1) return;
      const raw = this.buffer.subarray(0, end);
      this.buffer = this.buffer.subarray(end + 2);
      const size = /\{(\d+)\+?\}$/.exec(raw.subarray(Math.max(0, raw.length - 24)).toString('latin1'));
      // 字面量之后的半行不是新命令，原样转发
      const output = this.continuing ? raw : this.rewrite(raw);
      this.continuing = size !== null;
      if (output === null) {
        this.continuing = false;
        continue;
      }
      this.literal = size ? Number(size[1]) : 0;
      this.forward(Buffer.concat([output, Buffer.from('\r\n')]));
    }
  }

  private rewrite(raw: Buffer): Buffer | null {
    const line = raw.toString('latin1');
    const next = this.onLine(line);
    if (next === null) return null;
    return next === line ? raw : Buffer.from(next, 'latin1');
  }
}
