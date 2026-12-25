import { StdioServerTransport } from '@modelcontextprotocol/sdk/server/stdio.js';
import { parseAddress, parseAuthCode, parseDisplayName } from '../auth/account.ts';
import { endpointsFromEnv } from '../constants.ts';
import { MailError } from '../errors.ts';
import { type MailAccount, MailPool } from '../mail/client.ts';
import { DEFAULT_TIME_ZONE, isTimeZone } from '../mail/time.ts';
import { createSaver } from '../mcp/save.ts';
import { createMailServer } from '../mcp/server.ts';
import { QQ } from '../providers.ts';

/** 本机版入口：Claude 桌面扩展和 Claude Code 插件都用它，通过标准输入输出通信。只支持 QQ 邮箱。 */

/** 没填的设置项，有的客户端会原样传来 ${user_config.xxx}。 */
function setting(name: string): string {
  const value = (process.env[name] ?? '').trim();
  return value.startsWith('${') ? '' : value;
}

function readAccount(): MailAccount {
  const address = setting('QQMAIL_ADDRESS');
  const code = setting('QQMAIL_AUTH_CODE');
  const where = '请在 Claude 的扩展或插件设置里打开「QQ 邮箱」，填好邮箱地址和授权码，再重新开始对话。';
  if (!address || !code) throw new MailError('not_configured', `还没有填${address ? '授权码' : code ? ' QQ 邮箱地址' : ' QQ 邮箱地址和授权码'}。${where}`);
  const zone = setting('QQMAIL_TIME_ZONE') || Intl.DateTimeFormat().resolvedOptions().timeZone;
  try {
    return {
      address: parseAddress(address, QQ),
      authCode: parseAuthCode(code, QQ),
      displayName: parseDisplayName(setting('QQMAIL_NAME')),
      timeZone: isTimeZone(zone) ? zone : DEFAULT_TIME_ZONE,
    };
  } catch (error) {
    throw new MailError('not_configured', `${(error as Error).message}${where}`);
  }
}

const pool = new MailPool({
  provider: QQ,
  endpoints: endpointsFromEnv(QQ.envPrefix),
  networkAdvice:
    process.env.CLAUDE_CODE_REMOTE === 'true'
      ? // 云端会话只放行网页流量，在里面装这个插件连不上邮件服务器
        '现在是 Claude 的云端会话，通常只能访问网页，连不上邮件服务器，重试也没有用。请在自己电脑上的 Claude 里用，或者改用云端连接器。'
      : '请检查网络，稍后再试。开着 VPN 或代理的话，让 qq.com 直接连接（不走代理）再试。',
});
const tasks = new Set<Promise<unknown>>();
const downloads = setting('QQMAIL_DOWNLOADS');
const server = createMailServer({
  pool,
  account: readAccount,
  permissions: { organize: true, send: /^(?:1|true|yes|on)$/i.test(setting('QQMAIL_ALLOW_SEND')) },
  saveAttachment: downloads ? createSaver(downloads) : createSaver(),
  onTask: (task) => {
    tasks.add(task);
    void task.finally(() => tasks.delete(task));
  },
});

let closing = false;
async function shutdown(): Promise<void> {
  if (closing) return;
  closing = true;
  // 手头的事（比如信发出去了，正在清理草稿）办完再退出，但不会一直等
  setTimeout(() => process.exit(0), 8000).unref();
  await Promise.allSettled(tasks);
  await pool.close().catch(() => {});
  process.exit(0);
}
// Claude 先退出时，写不出去的结果直接丢掉，不要因此崩溃。桌面版自带的环境可能会换掉标准输出，不一定有 on
process.stdout.on?.('error', () => {});
process.stdin.on('end', () => void shutdown());
process.stdin.on('close', () => void shutdown());
process.on('SIGINT', () => void shutdown());
process.on('SIGTERM', () => void shutdown());

await server.connect(new StdioServerTransport());
