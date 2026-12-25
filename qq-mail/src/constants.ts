/** 版本号：打包时会写进插件清单、桌面扩展清单和 MCP 服务信息。 */
export const VERSION = '0.6.1';

export interface MailEndpoints {
  imapHost: string;
  imapPort: number;
  smtpHost: string;
  smtpPort: number;
}

/**
 * 换掉邮件服务器的地址，只给部署者和测试用。平时用 providers.ts 里的官方地址。
 * 任何来自网页或工具调用的输入都不能改变它（否则服务器会变成任意地址的跳板）。
 */
export function endpointsFromEnv(prefix: 'QQMAIL' | 'MAIL163', env: NodeJS.ProcessEnv = process.env): Partial<MailEndpoints> {
  const imapHost = env[`${prefix}_IMAP_HOST`];
  const imapPort = toPort(env[`${prefix}_IMAP_PORT`]);
  const smtpHost = env[`${prefix}_SMTP_HOST`];
  const smtpPort = toPort(env[`${prefix}_SMTP_PORT`]);
  return { ...(imapHost ? { imapHost } : {}), ...(imapPort ? { imapPort } : {}), ...(smtpHost ? { smtpHost } : {}), ...(smtpPort ? { smtpPort } : {}) };
}

function toPort(value: string | undefined): number | null {
  const port = Number(value);
  return Number.isInteger(port) && port > 0 && port < 65536 ? port : null;
}

export const LIMITS = {
  /** 一次搜索最多返回多少封。 */
  searchMaxResults: 50,
  searchDefaultResults: 20,
  /** 一次搜索最多翻看多少封信头；没翻完会给出 cursor 继续。 */
  searchMaxScanned: 3000,
  /** 搜正文要下载内容，所以一次看得更少。 */
  searchMaxScannedWithBody: 300,
  /** 每批取多少封信头。 */
  scanBatch: 200,
  scanBatchWithBody: 40,
  /** 单次工具调用的时间预算（毫秒）。 */
  searchDeadlineMs: 25_000,
  /** 一次返回的正文字符数。Claude Code 的单次结果上限约 25,000 token。 */
  bodyChars: 20_000,
  /** 从服务器取正文时，每个文本部分最多取多少字节。 */
  bodyFetchBytes: 2_000_000,
  /** 转发和修改草稿时正文必须完整，多取一些；还不够就不做，不能悄悄少一截。 */
  wholeBodyBytes: 12_000_000,
  snippetFetchBytes: 3_000,
  snippetChars: 140,
  bodySearchFetchBytes: 64_000,
  /** 附件。 */
  attachmentTextChars: 50_000,
  attachmentMaxBytes: 15_000_000,
  attachmentImageMaxBytes: 1_000_000,
  forwardMaxBytes: 20_000_000,
  /** 存到自己电脑上的附件可以大一些。 */
  saveMaxBytes: 60_000_000,
  /** 对话。 */
  threadScanPerFolder: 600,
  threadMaxMessages: 15,
  threadBodyChars: 4_000,
  /** 一次最多改动多少封。 */
  modifyMaxMessages: 100,
  recipientsMax: 50,
} as const;
