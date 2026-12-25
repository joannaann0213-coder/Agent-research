import { connect } from 'node:tls';
import type { MailPool } from '../mail/client.ts';

/** 只建立加密连接、读一句欢迎语，不登录。结果缓存一分钟，避免被人反复刷。 */
export class Reachability {
  private readonly pool: MailPool;
  private cached: { until: number; result: Promise<{ imap: boolean; smtp: boolean }> } | null = null;

  constructor(pool: MailPool) {
    this.pool = pool;
  }

  check(): Promise<{ imap: boolean; smtp: boolean }> {
    if (this.cached && this.cached.until > Date.now()) return this.cached.result;
    const { imapHost, imapPort, smtpHost, smtpPort } = this.pool.endpoints();
    const result = Promise.all([this.greets(imapHost, imapPort, /^\* OK/i), this.greets(smtpHost, smtpPort, /^220/)]).then(([imap, smtp]) => ({ imap, smtp }));
    this.cached = { until: Date.now() + 60_000, result };
    return result;
  }

  private greets(host: string, port: number, expected: RegExp): Promise<boolean> {
    return new Promise((resolve) => {
      const socket = connect({ host, port, servername: host, ...this.pool.tls });
      let text = '';
      const finish = (ok: boolean): void => {
        socket.destroy();
        resolve(ok);
      };
      socket.setTimeout(8_000, () => finish(false));
      socket.on('error', () => finish(false));
      socket.on('close', () => resolve(false));
      socket.on('data', (chunk: Buffer) => {
        text += chunk.toString('latin1');
        if (text.length > 4 || text.includes('\n')) finish(expected.test(text));
      });
    });
  }
}
