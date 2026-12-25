import { ImapFlow } from 'imapflow';
import { SMTPServer } from 'smtp-server';
import type { MailEndpoints } from '../../src/constants.ts';
import { type MailAccount, MailPool } from '../../src/mail/client.ts';
import { createCerts, type TestCerts } from './certs.ts';
import { createTestDir, type Dovecot, SECOND_CODE, SECOND_USER, SECOND_USER_163, startDovecot, TEST_CODE, TEST_USER_126 } from './dovecot.ts';
import { NETEASE } from '../../src/providers.ts';
import { type Flavour, QQ_SERVER } from './flavours.ts';
import { type QuirkProxy, startQuirkProxy } from './quirks.ts';

export interface SentMail {
  from: string;
  to: string[];
  raw: Buffer;
}

export interface SmtpBehaviour {
  /** 收下邮件后由服务器自己在「已发送」存一份（QQ 和 163 的默认行为）。 */
  autoSave: boolean;
  /** 先回答「收下了」，过这么多毫秒才存好那一份。 */
  autoSaveDelayMs: number;
  /** 服务器自己存的那份，邮件编号被换掉。 */
  replaceMessageId: boolean;
  /** 收完内容后不回答、直接断线：不知道到底发出去没有。 */
  hangUpAfterData: boolean;
  /** 收信服务器能登录，发信服务器不让登录。 */
  rejectLogin: boolean;
  /** 收完内容后明确拒收。 */
  rejectData: string | null;
  /** 拒收这个收件人。 */
  rejectRecipient: string | null;
}

export interface TestEnv {
  account: MailAccount;
  certs: TestCerts;
  endpoints: MailEndpoints;
  pool: MailPool;
  proxy: QuirkProxy;
  dovecot: Dovecot;
  sent: SentMail[];
  smtp: SmtpBehaviour;
  /** 直接写进邮箱（不经过模仿怪脾气的代理）。返回 UID。 */
  deliver(folder: string, raw: Buffer | string, options?: { date?: Date; flags?: string[] }): Promise<number>;
  /** 直连后端，用来核对真实状态。 */
  direct: ImapFlow;
  stop(): Promise<void>;
}

export async function startEnv(flavour: Flavour = QQ_SERVER): Promise<TestEnv> {
  const { provider, user } = flavour;
  const { dir, remove } = createTestDir();
  const certs = createCerts(dir);
  const accounts: Record<string, string> = { [user]: TEST_CODE, ...(provider === NETEASE ? { [SECOND_USER_163]: SECOND_CODE, [TEST_USER_126]: TEST_CODE } : { [SECOND_USER]: SECOND_CODE }) };
  const dovecot = await startDovecot(dir, accounts, flavour.folders);
  const proxy = await startQuirkProxy(dovecot.port, certs, flavour);

  const direct = new ImapFlow({
    host: '127.0.0.1', port: dovecot.port, secure: false, doSTARTTLS: false, auth: { user, pass: TEST_CODE }, logger: false, disableAutoIdle: true,
  });
  direct.on('error', () => {});
  try {
    await direct.connect();
    await direct.list();
  } catch (error) {
    // 不收拾的话，留在后台的邮件服务器会让测试一直不结束
    await proxy.stop();
    await dovecot.stop();
    throw new Error(`测试邮箱打不开。项目目录要让 nobody 用户也能进入：${dir}`, { cause: error });
  }

  const deliver: TestEnv['deliver'] = async (folder, raw, options = {}) => {
    const content = Buffer.isBuffer(raw) ? raw : Buffer.from(raw.replace(/\r?\n/g, '\r\n'));
    const result = await direct.append(folder, content, options.flags ?? [], options.date ?? new Date());
    if (!result || !result.uid) throw new Error('写入测试邮件失败');
    return result.uid;
  };

  const sent: SentMail[] = [];
  const smtp: SmtpBehaviour = { autoSave: false, autoSaveDelayMs: 0, replaceMessageId: false, hangUpAfterData: false, rejectLogin: false, rejectData: null, rejectRecipient: null };
  const server = new SMTPServer({
    secure: true,
    cert: certs.cert,
    key: certs.key,
    authMethods: ['LOGIN', 'PLAIN'],
    logger: false,
    onAuth(auth, _session, callback) {
      if (!smtp.rejectLogin && auth.username && auth.password && accounts[auth.username] === auth.password) callback(null, { user: auth.username });
      else callback(Object.assign(new Error(flavour.smtpLoginFailed.text), { responseCode: flavour.smtpLoginFailed.code }));
    },
    onRcptTo(address, _session, callback) {
      if (smtp.rejectRecipient && address.address === smtp.rejectRecipient) {
        const error = new Error('Mailbox unavailable or access denied') as Error & { responseCode: number };
        error.responseCode = 550;
        callback(error);
      } else callback();
    },
    onData(stream, session, callback) {
      const chunks: Buffer[] = [];
      stream.on('data', (chunk: Buffer) => chunks.push(chunk));
      stream.on('end', () => {
        const raw = Buffer.concat(chunks);
        if (smtp.rejectData) {
          const error = new Error(smtp.rejectData) as Error & { responseCode: number };
          error.responseCode = 550;
          callback(error);
          return;
        }
        sent.push({ from: session.envelope.mailFrom ? session.envelope.mailFrom.address : '', to: session.envelope.rcptTo.map((item) => item.address), raw });
        if (smtp.hangUpAfterData) {
          for (const connection of server.connections) connection.close();
          return;
        }
        if (!smtp.autoSave) callback(null, 'OK: queued as.');
        else {
          const copy = smtp.replaceMessageId ? Buffer.from(raw.toString('latin1').replace(/^Message-ID: .*$/im, 'Message-ID: <tencent_1@qq.com>'), 'latin1') : raw;
          const save = (): Promise<unknown> => deliver(flavour.sent, copy, { flags: ['\\Seen'] });
          if (smtp.autoSaveDelayMs > 0) {
            setTimeout(() => void save(), smtp.autoSaveDelayMs);
            callback(null, 'OK: queued as.');
          } else void save().then(() => callback(null, 'OK: queued as.'));
        }
      });
    },
  });
  server.on('error', () => {});
  await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', () => resolve()));
  const address = server.server.address();

  const endpoints: MailEndpoints = {
    imapHost: 'localhost',
    imapPort: proxy.port,
    smtpHost: 'localhost',
    smtpPort: typeof address === 'object' && address ? address.port : 0,
  };
  const pool = new MailPool({ provider, endpoints, tls: { ca: certs.ca } });
  return {
    account: { address: user, authCode: TEST_CODE, displayName: '测试用户', timeZone: 'Asia/Shanghai' },
    certs, endpoints, pool, proxy, dovecot, sent, smtp, deliver, direct,
    stop: async () => {
      await pool.close();
      direct.close();
      await proxy.stop();
      await new Promise<void>((resolve) => server.close(() => resolve()));
      await dovecot.stop();
      remove();
    },
  };
}
