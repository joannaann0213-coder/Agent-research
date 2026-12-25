import { isTimeZone } from '../mail/time.ts';

/** 部署时填的两项设置。缺了就在首页说明怎么补，不让服务在不安全的状态下工作。 */
export interface Config {
  secret: string;
  /** 允许连接的邮箱；null 表示不限（要明确写 * 才行）。 */
  allowed: Set<string> | null;
  problems: string[];
  /** 固定的对外网址。不填时按访问者用的网址来。 */
  publicUrl: string | null;
  /**
   * 首页上给用户复制的网址。Vercel 每次部署另有一个临时网址，要登录 Vercel 才能打开，
   * Claude 和 ChatGPT 连不上，所以用户从哪个网址进来都显示正式的那个。
   */
  shareUrl: string | null;
  timeZone: string | null;
}

export function readConfig(env: NodeJS.ProcessEnv): Config {
  const problems: string[] = [];
  const secret = (env.QQMAIL_SECRET ?? '').trim();
  if (!secret) problems.push('还没有设置 QQMAIL_SECRET。它是加密用的密钥，随便敲 32 个以上的字母和数字，不用记住。');
  else if (secret.length < 32 || new Set(secret).size < 8) problems.push('QQMAIL_SECRET 太简单了。请换成 32 个以上、不重复排列的字母和数字。');

  const entries = (env.QQMAIL_ALLOWED ?? '').toLowerCase().split(/[\s,，;；、]+/).filter(Boolean);
  if (entries.length === 0) problems.push('还没有设置 QQMAIL_ALLOWED。它是允许连接的邮箱名单，填你自己的 QQ 邮箱或 163 邮箱地址，多个用逗号隔开。');
  const allowed = entries.includes('*') ? null : new Set(entries.map((entry) => (/^\d{5,12}$/.test(entry) ? `${entry}@qq.com` : entry)));

  const timeZone = (env.QQMAIL_TIME_ZONE ?? '').trim();
  const publicUrl = /^https?:\/\/[^/]+/.exec((env.QQMAIL_PUBLIC_URL ?? '').trim())?.[0].toLowerCase() ?? null;
  const production = env.VERCEL ? (env.VERCEL_PROJECT_PRODUCTION_URL ?? '').trim().toLowerCase() : '';
  return {
    secret,
    allowed,
    problems,
    publicUrl,
    // 临时网站（*.tmp.now）被认领以后网址可能会换，所以按访问者用的网址显示。
    shareUrl: publicUrl ?? (/^[\w.-]+$/.test(production) && !production.endsWith('.tmp.now') ? `https://${production}` : null),
    timeZone: timeZone && isTimeZone(timeZone) ? timeZone : null,
  };
}
