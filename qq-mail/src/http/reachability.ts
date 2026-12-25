import { connect, type ConnectionOptions } from 'node:tls';
import type { MailPool } from '../mail/client.ts';

/** 和真正连接时一样：建立加密连接最多等 12 秒，欢迎语最多等 10 秒。 */
const WAIT = { connect: 12_000, greeting: 10_000 };

/** 只建立加密连接、读一句欢迎语，不登录。结果缓存一分钟，避免被人反复刷。连不上时把卡在哪一步写进日志。 */
export class Reachability {
  private readonly pool: MailPool;
  private readonly wait: typeof WAIT;
  private cached: { until: number; result: Promise<{ imap: boolean; smtp: boolean }> } | null = null;

  constructor(pool: MailPool, wait = WAIT) {
    this.pool = pool;
    this.wait = wait;
  }

  check(): Promise<{ imap: boolean; smtp: boolean }> {
    if (this.cached && this.cached.until > Date.now()) return this.cached.result;
    const { imapHost, imapPort, smtpHost, smtpPort } = this.pool.endpoints();
    const result = Promise.all([
      this.greets(imapHost, imapPort, /^\* OK/i, this.pool.imapTls),
      this.greets(smtpHost, smtpPort, /^220/, this.pool.tls),
    ]).then(([imap, smtp]) => ({ imap, smtp }));
    this.cached = { until: Date.now() + 60_000, result };
    return result;
  }

  private greets(host: string, port: number, expected: RegExp, options: ConnectionOptions | undefined): Promise<boolean> {
    return new Promise((resolve) => {
      const socket = connect({ host, port, servername: host, ...options });
      const addresses: string[] = [];
      let step = 'tcp connect';
      let text = '';
      let timer: NodeJS.Timeout;
      const finish = (problem?: string): void => {
        clearTimeout(timer);
        // 收尾时的 close 不算新的问题
        socket.removeAllListeners('close');
        socket.destroy();
        if (problem) console.warn(`unreachable: ${host}:${port} at ${step} (${problem}), address: ${addresses.join(' ') || 'none'}`);
        resolve(!problem);
      };
      const waitFor = (ms: number): void => {
        clearTimeout(timer);
        timer = setTimeout(() => finish('no answer'), ms);
      };
      waitFor(this.wait.connect);
      socket.on('lookup', (_error, address) => addresses.push(address));
      socket.on('connect', () => (step = 'tls handshake'));
      socket.on('secureConnect', () => {
        step = 'greeting';
        waitFor(this.wait.greeting);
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
