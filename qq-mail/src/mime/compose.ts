import { randomUUID } from 'node:crypto';
import MailComposer from 'nodemailer/lib/mail-composer';
import { LIMITS } from '../constants.ts';
import { MailError } from '../errors.ts';
import { formatAddress, type MailAddress, parseAddresses } from './headers.ts';
import { embedHtml, escapeHtml, textToHtml } from './html.ts';
import { hasCjk, oneLine } from './text.ts';

export interface OutgoingAttachment {
  filename: string;
  contentType: string;
  content: Buffer;
  /** 正文里显示的图片。 */
  contentId?: string;
}

export interface OutgoingMessage {
  from: MailAddress;
  to: MailAddress[];
  cc: MailAddress[];
  bcc: MailAddress[];
  subject: string;
  text: string;
  html: string;
  messageId: string;
  date: Date;
  inReplyTo?: string;
  references?: string[];
  attachments?: OutgoingAttachment[];
}

/** 被回复或被转发的那封信。 */
export interface OriginalMessage {
  messageId: string;
  inReplyTo: string[];
  references: string[];
  subject: string;
  from: MailAddress[];
  replyTo: MailAddress[];
  to: MailAddress[];
  cc: MailAddress[];
  date: Date | null;
  text: string;
  html?: string;
}

const ADDRESS = /^[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[^\s@<>()[\]\\,;:"'，；。]+\.[^\s@<>()[\]\\,;:"'，；。]{2,}$/;

/** 把「张三 <a@qq.com>；b@163.com」这样的收件人写法拆开并检查。 */
export function parseRecipients(input: string | string[] | undefined, label: string): MailAddress[] {
  const values = (Array.isArray(input) ? input : [input ?? '']).filter((value) => value.trim() !== '');
  const result: MailAddress[] = [];
  for (const value of values) {
    // 中文标点也当作分隔符，但引号里的名字不动。
    const normalized = value.replace(/"[^"]*"|[，；、\r\n]/g, (part) => (part.startsWith('"') ? part : ',')).replace(/＜/g, '<').replace(/＞/g, '>');
    for (const entry of parseAddresses(normalized)) {
      const address = entry.address.trim();
      if (address.length > 254 || !ADDRESS.test(address)) {
        throw new MailError('invalid_input', `${label}里的「${oneLine(address || entry.name).slice(0, 80)}」不是有效的邮箱地址，请写完整地址，例如 name@example.com。`);
      }
      result.push({ name: oneLine(entry.name).slice(0, 100), address });
    }
  }
  return result;
}

/** 同一个地址只留第一次出现的位置（收件人优先于抄送，抄送优先于密送）。 */
export function dedupeRecipients(lists: { to: MailAddress[]; cc: MailAddress[]; bcc: MailAddress[] }): {
  to: MailAddress[];
  cc: MailAddress[];
  bcc: MailAddress[];
} {
  const seen = new Set<string>();
  const unique = (list: MailAddress[]): MailAddress[] =>
    list.filter(({ address }) => {
      const key = address.toLowerCase();
      if (!key || seen.has(key)) return false;
      seen.add(key);
      return true;
    });
  const result = { to: unique(lists.to), cc: unique(lists.cc), bcc: unique(lists.bcc) };
  const count = result.to.length + result.cc.length + result.bcc.length;
  if (count > LIMITS.recipientsMax) {
    throw new MailError('invalid_input', `收件人、抄送和密送加起来有 ${count} 个，一次最多 ${LIMITS.recipientsMax} 个。`);
  }
  return result;
}

const REPLY_PREFIX = /^\s*(?:re|aw|sv|回复|回覆|答复|答覆)\s*(?:[[(（]\s*\d+\s*[\])）])?\s*[:：]\s*/i;
const FORWARD_PREFIX = /^\s*(?:fw|fwd|转发|轉發|轉寄|转寄)\s*[:：]\s*/i;

function stripPrefix(subject: string, prefix: RegExp): string {
  let value = subject.trim();
  for (let i = 0; i < 20 && prefix.test(value); i++) value = value.replace(prefix, '');
  return value;
}

export function replySubject(subject: string, chinese: boolean): string {
  return `${chinese ? '回复：' : 'Re: '}${stripPrefix(subject, REPLY_PREFIX)}`;
}

export function forwardSubject(subject: string, chinese: boolean): string {
  return `${chinese ? '转发：' : 'Fwd: '}${stripPrefix(subject, FORWARD_PREFIX)}`;
}

export function replyRecipients(
  original: OriginalMessage,
  self: string,
  replyAll: boolean,
): { to: MailAddress[]; cc: MailAddress[] } {
  const isSelf = ({ address }: MailAddress): boolean => address.toLowerCase() === self.toLowerCase();
  const others = (list: MailAddress[]): MailAddress[] => list.filter((item) => item.address && !isSelf(item));

  // 回复自己发出去的信，意思是继续写给原来的收件人。
  if (original.from.some(isSelf) && others(original.to).length > 0) {
    return { to: others(original.to), cc: replyAll ? others(original.cc) : [] };
  }
  const target = original.replyTo.some((item) => item.address) ? original.replyTo : original.from;
  const primary = target.filter((item) => item.address);
  if (!replyAll) return { to: primary, cc: [] };
  return { to: [...primary, ...others(original.to)], cc: others(original.cc) };
}

/** 回信要带上的 References：让各家邮箱把往来邮件归到同一个对话。 */
export function replyReferences(original: OriginalMessage): { inReplyTo?: string; references?: string[] } {
  if (!original.messageId) return {};
  const chain = original.references.length > 0 ? original.references : original.inReplyTo.slice(0, 1);
  const all = [...new Set([...chain, original.messageId])];
  const references = all.length > 20 ? [all[0]!, ...all.slice(-19)] : all;
  return { inReplyTo: original.messageId, references };
}

export function isChineseContext(...texts: string[]): boolean {
  return texts.some(hasCjk);
}

/** 在自己写的内容下面附上原邮件。html 有值时原样保留对方的排版（转发时用）。 */
export function withOriginal(
  own: string,
  original: OriginalMessage,
  options: { chinese: boolean; timeZone: string; keepHtml: boolean },
): { text: string; html: string } {
  const { chinese } = options;
  const address = (list: MailAddress[]): string =>
    list
      .slice(0, 30)
      .map((item) => formatAddress(item))
      .join('; ') + (list.length > 30 ? ` 等 ${list.length} 人` : '');

  const rows: [string, string][] = [
    [chinese ? '发件人' : 'From', address(original.from)],
    [chinese ? '发送时间' : 'Date', original.date ? formatQuoteDate(original.date, options.timeZone, chinese) : ''],
    [chinese ? '收件人' : 'To', address(original.to)],
    [chinese ? '抄送' : 'Cc', address(original.cc)],
    [chinese ? '主题' : 'Subject', original.subject],
  ];
  const shown = rows.filter(([, value]) => value !== '');
  const title = `------------------ ${chinese ? '原始邮件' : 'Original'} ------------------`;
  const quoted = original.text.slice(0, 100_000);

  const text = `${own.trimEnd()}\n\n\n${title}\n${shown.map(([key, value]) => `${key}: ${value}`).join('\n')}\n\n${quoted}`;
  const header = shown.map(([key, value]) => `<div><b>${key}:</b> ${escapeHtml(value)}</div>`).join('');
  const body = options.keepHtml && original.html ? embedHtml(original.html) : textToHtml(quoted);
  const html =
    `${textToHtml(own.trimEnd())}\n<div><br></div><div><br></div>\n<div style="color:#909090;font-size:12px">${title}</div>\n` +
    `<div style="font-size:12px;background:#f2f2f2;padding:8px">${header}</div>\n<div><br></div>\n<div>${body}</div>`;
  return { text, html };
}

function formatQuoteDate(date: Date, timeZone: string, chinese: boolean): string {
  const format = (locale: string): string =>
    new Intl.DateTimeFormat(locale, {
      timeZone,
      year: 'numeric',
      month: chinese ? 'long' : 'short',
      day: 'numeric',
      weekday: chinese ? 'long' : 'short',
      hour: '2-digit',
      minute: '2-digit',
      hourCycle: 'h23',
    }).format(date);
  return chinese ? format('zh-CN') : format('en-US');
}

export function newMessageId(fromAddress: string): string {
  const domain = fromAddress.split('@')[1]?.toLowerCase() || 'qq.com';
  return `<${randomUUID()}@${domain}>`;
}

/** 生成完整的邮件原文。草稿要保留密送名单，正式发出的不能带。 */
export async function buildRaw(message: OutgoingMessage, options: { keepBcc: boolean }): Promise<Buffer> {
  const composer = new MailComposer({
    from: message.from,
    to: message.to,
    cc: message.cc,
    bcc: message.bcc,
    subject: oneLine(message.subject),
    messageId: message.messageId,
    date: message.date,
    ...(message.inReplyTo ? { inReplyTo: message.inReplyTo } : {}),
    ...(message.references?.length ? { references: message.references } : {}),
    text: message.text,
    html: `<div style="font-size:14px;line-height:1.7">\n${message.html}\n</div>`,
    attachments: (message.attachments ?? []).map((item) => ({
      filename: item.filename,
      contentType: item.contentType,
      content: item.content,
      ...(item.contentId ? { cid: item.contentId, contentDisposition: 'inline' } : { contentDisposition: 'attachment' }),
    })),
    textEncoding: 'base64',
    encoding: 'base64',
    newline: 'win',
    disableFileAccess: true,
    disableUrlAccess: true,
  });
  const node = composer.compile();
  node.keepBcc = options.keepBcc;
  return await node.build();
}
