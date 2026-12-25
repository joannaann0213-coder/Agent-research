import { Readable } from 'node:stream';
import SMTPConnection from 'nodemailer/lib/smtp-connection';
import { cleanServerText, MailError } from '../errors.ts';
import { oneLine } from '../mime/text.ts';
import type { Provider } from '../providers.ts';
import { authFailed, type MailAccount, type MailPool } from './client.ts';

interface SmtpError extends Error {
  code?: string;
  command?: string;
  responseCode?: number;
  response?: string;
  rejected?: string[];
}

/**
 * 通过 SMTP 发出去，返回被服务器拒绝的收件人（其余的已发出）。
 *
 * 绝不自动重发：内容开始传之后如果连接断了，信可能已经发出，重发会让对方收到两封。
 * 所以要自己记录「内容有没有开始传」，不能只看出错信息。
 */
export async function deliver(pool: MailPool, account: MailAccount, raw: Buffer, recipients: string[]): Promise<{ rejected: string[] }> {
  let bodyStarted = false;
  const body = new Readable({
    read() {
      bodyStarted = true;
      this.push(raw);
      this.push(null);
    },
  });
  return await withSmtp(
    pool,
    account,
    (connection, resolve, reject) => {
      connection.send({ from: account.address, to: [...new Set(recipients)], size: raw.length }, body, (error, info) => {
        if (error) reject(error);
        else resolve({ rejected: (info?.rejected ?? []).map(String) });
      });
    },
    (error) => toSendError(error, bodyStarted, pool),
  );
}

/** 只登录，不发信：确认这个授权码也能用来发信。 */
export async function verifySmtp(pool: MailPool, account: MailAccount): Promise<void> {
  await withSmtp<void>(pool, account, (_connection, resolve) => resolve(), (error) => toLoginError(error, pool));
}

async function withSmtp<T>(
  pool: MailPool,
  account: MailAccount,
  action: (connection: SMTPConnection, resolve: (value: T) => void, reject: (error: Error) => void) => void,
  explain: (error: SmtpError) => MailError,
): Promise<T> {
  const { smtpHost, smtpPort } = pool.endpoints(account.address);
  const connection = new SMTPConnection({
    host: smtpHost,
    port: smtpPort,
    secure: smtpPort !== 587,
    requireTLS: true,
    // 不把运行这个程序的电脑名写进邮件头
    name: '[127.0.0.1]',
    connectionTimeout: 12_000,
    greetingTimeout: 10_000,
    socketTimeout: 40_000,
    logger: false,
    ...(pool.tls ? { tls: pool.tls } : {}),
  });
  try {
    const result = await new Promise<T>((resolve, reject) => {
      // 结束之后服务器再说什么都不影响结果（QQ 收到 QUIT 后有时会回一段乱码）
      connection.on('error', reject);
      connection.once('end', () => reject(Object.assign(new Error('closed'), { code: 'ECONNECTION' })));
      connection.connect((connectError) => {
        if (connectError) return reject(connectError);
        connection.login({ user: account.address, pass: account.authCode }, (loginError) => {
          if (loginError) reject(loginError);
          else action(connection, resolve, reject);
        });
      });
    });
    connection.quit();
    return result;
  } catch (error) {
    connection.close();
    throw explain(error as SmtpError);
  }
}

const loginRefused = (error: SmtpError): boolean => error.code === 'EAUTH' || error.responseCode === 535;

interface Context {
  provider: Provider;
  networkAdvice: string;
}

function toLoginError(error: SmtpError, { provider, networkAdvice }: Context): MailError {
  const text = cleanServerText(error.response ?? '');
  if (loginRefused(error)) return authFailed(provider, text, error);
  return new MailError('unreachable', `连不上发信服务器（${text || cleanServerText(error.code ?? '未知错误', 60)}）。${networkAdvice}`, { cause: error });
}

function toSendError(error: SmtpError, bodyStarted: boolean, { provider, networkAdvice }: Context): MailError {
  const text = cleanServerText(error.response ?? '');
  const detail = text ? `（${text}）` : '';
  if (loginRefused(error)) return authFailed(provider, text, error);
  if (error.command === 'RCPT TO') {
    const who = (error.rejected ?? []).slice(0, 5).map((address) => oneLine(String(address)).slice(0, 80)).join('、');
    return new MailError('rejected', `没有发出去：服务器不接受收件人${who ? `「${who}」` : ''}${detail}。请核对地址。`, { cause: error });
  }
  if (error.responseCode && error.responseCode >= 400) {
    return new MailError('rejected', `没有发出去：${provider.name}拒绝了这封信${detail}。常见原因是内容被判为垃圾邮件，或者短时间内发得太多。`, { cause: error });
  }
  if (bodyStarted) {
    return new MailError('send_unknown', '发送过程中连接断了，不确定有没有发出去。请先看「已发送」文件夹或问一下对方，确认没有发出再重发。', { cause: error });
  }
  return new MailError('unreachable', `没有发出去：连不上发信服务器（${cleanServerText(error.code ?? '未知错误', 60)}）。${networkAdvice}`, { cause: error });
}
