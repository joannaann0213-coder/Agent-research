import { VERSION } from '../constants.ts';
import { cleanServerText, errorTag, MailError } from '../errors.ts';
import { type MailAccount, type MailPool, toMailError } from './client.ts';
import { type FolderRole, listFolders } from './folders.ts';
import { loadMessage } from './read.ts';
import { EMPTY_CRITERIA, searchMessages } from './search.ts';
import { verifySmtp } from './smtp.ts';
import { formatTime } from './time.ts';

export interface CheckStep {
  label: string;
  ok: boolean;
  detail: string;
}

export interface ConnectionCheck {
  steps: CheckStep[];
  /** 收件箱是空的，或者最早的邮件也在最近一个月以内：多半是邮箱只给了最近 30 天的。 */
  recentOnly: { oldest: Date | null } | null;
  /** 有问题时给开发者看的信息，不含邮件内容和授权码。 */
  technical: string;
}

const MONTH = 31 * 86_400_000;
/** 试着列出几封、读几封。 */
const LIST = 5;
const READ = 3;
/** 总共最多等这么久。Claude 等一次调用一般不超过 60 秒，超过就什么结果都看不到了。 */
const BUDGET_MS = 40_000;

/** 少了这个文件夹，什么事做不了。 */
const NEEDED: { role: FolderRole; effect: string; organize?: true }[] = [
  { role: 'inbox', effect: '看不了收件箱' },
  { role: 'sent', effect: '看不到自己发过的信' },
  { role: 'drafts', effect: '存不了草稿', organize: true },
  { role: 'trash', effect: '删不了邮件', organize: true },
];

/**
 * 从登录到读信逐项试一遍，用的就是平时那些代码，所以这里通过，平时就能用。
 * 不改动邮箱，也不把邮件内容交出去。
 */
export async function checkConnection(pool: MailPool, account: MailAccount, options: { organize: boolean; send: boolean; budgetMs?: number }): Promise<ConnectionCheck> {
  const deadline = Date.now() + (options.budgetMs ?? BUDGET_MS);
  const steps: CheckStep[] = [];
  const problems: string[] = [];
  let abilities = '';
  let stalled = false;
  const fail = (label: string, error: unknown): null => {
    steps.push({ label, ok: false, detail: toMailError(error, pool).message });
    problems.push(`${label}：${errorTag(error)}`);
    return null;
  };
  const attempt = async <T>(label: string, action: () => Promise<T>, describe: (value: T) => string): Promise<T | null> => {
    if (stalled) return null;
    try {
      const value = await within(action(), deadline - Date.now(), () => (stalled = true));
      steps.push({ label, ok: true, detail: describe(value) });
      return value;
    } catch (error) {
      return fail(label, error);
    }
  };
  const done = (recentOnly: ConnectionCheck['recentOnly'] = null): ConnectionCheck => {
    const where = `${pool.provider.id} ${VERSION}，Node ${process.versions.node}，${process.platform}`;
    const technical = problems.length > 0 ? [where, abilities ? `服务器支持：${abilities}` : '', ...problems].filter(Boolean).join('；') : '';
    return { steps, recentOnly, technical };
  };

  const login = await attempt(
    '登录',
    () => pool.run(account, { readOnly: true }, async (client) => void (abilities = cleanServerText([...client.capabilities.keys()].join(' '), 300))),
    () => account.address,
  );
  if (login === null) return done();

  await attempt(
    '文件夹',
    async () => {
      const folders = await pool.run(account, { readOnly: true }, (client) => listFolders(client, { refresh: true }));
      const missing = NEEDED.filter(({ role, organize }) => (options.organize || !organize) && !folders.some((folder) => folder.role === role)).map(({ effect }) => effect);
      if (missing.length > 0) throw new MailError('folder_not_found', `有的常用文件夹没找到，所以${missing.join('，')}。`);
      return folders;
    },
    (folders) => {
      const others = folders.filter((folder) => !folder.role).length;
      return `${folders.filter((folder) => folder.role).map((folder) => folder.label).join('、')}都在${others > 0 ? `，另外还有 ${others} 个文件夹` : ''}`;
    },
  );

  const inbox = await attempt(
    '收件箱',
    () =>
      pool.run(account, { readOnly: true }, async (client) => {
        const { hits, unreadable } = await searchMessages(client, { criteria: EMPTY_CRITERIA, limit: LIST, timeZone: account.timeZone });
        const total = client.mailbox ? client.mailbox.exists : 0;
        if (unreadable > 0) throw new MailError('mail_error', `一共 ${total} 封，但最新的邮件里有 ${unreadable} 封没能读出来。`);
        const first = total > 0 ? await client.fetchAll(`1:${Math.min(total, 20)}`, { internalDate: true }) : [];
        const times = first.map(({ internalDate }) => (internalDate instanceof Date ? internalDate.getTime() : Number.NaN)).filter((time) => time > 0);
        const newest = Math.max(0, ...hits.map((hit) => hit.date?.getTime() ?? 0));
        return { hits, total, newest, oldest: times.length > 0 ? Math.min(...times) : null };
      }),
    ({ total, newest }) => (total === 0 ? '现在是空的' : `${total} 封${newest > 0 ? `，最新一封的时间是 ${formatTime(new Date(newest), account.timeZone)}` : ''}`),
  );

  if (inbox && inbox.hits.length > 0) {
    if (inbox.hits.every((hit) => hit.attachments === null)) fail('搜索', new MailError('mail_error', '看不出邮件里有没有附件，所以按附件或正文搜索会找不全。读信和下载附件不受影响。'));
    const sample = inbox.hits.slice(0, READ);
    await attempt(
      '读信',
      async () => {
        let opened = 0;
        for (const { id } of sample) {
          const message = await pool.run(account, { readOnly: true }, (client) => loadMessage(client, id)).catch((error: unknown) => {
            // 可能刚好被移走。一封都找不到才算有问题
            if (error instanceof MailError && error.code === 'not_found') return null;
            throw error;
          });
          if (message?.missing) throw new MailError('mail_error', '邮件列得出来，但正文没有下载成功。');
          if (message) opened++;
        }
        if (opened === 0) throw new MailError('mail_error', '邮件列得出来，但一封也打不开。');
        return opened;
      },
      (opened) => `最新的 ${opened} 封都能打开`,
    );
  }

  if (options.send) await attempt('发信', () => verifySmtp(pool, account), () => '能登录发信服务器（只是检查，没有发信）');

  if (inbox?.total === 0) return done({ oldest: null });
  const oldest = inbox?.oldest ?? null;
  return done(oldest !== null && Date.now() - oldest < MONTH ? { oldest: new Date(oldest) } : null);
}

/** 到时间还没有结果就不等了。 */
async function within<T>(work: Promise<T>, ms: number, onTimeout: () => void): Promise<T> {
  let timer: NodeJS.Timeout | undefined;
  try {
    return await Promise.race([
      work,
      new Promise<never>((_, reject) => {
        timer = setTimeout(() => {
          onTimeout();
          reject(new MailError('timeout', '等了很久都没有回应，检查到这里就停了。请过几分钟再试一次。'));
        }, Math.max(0, ms));
      }),
    ]);
  } finally {
    clearTimeout(timer);
  }
}
