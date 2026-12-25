import type { FetchMessageObject, ImapFlow } from 'imapflow';
import { MailError } from '../errors.ts';
import { decodeBytes, decodeTransfer } from '../mime/charset.ts';
import { type HtmlLink, htmlToText } from '../mime/html.ts';
import type { BodySection, PartInfo } from '../mime/structure.ts';
import { stripInvisible, tidyText, unwrapFlowed } from '../mime/text.ts';

export interface RenderedText {
  text: string;
  links: HtmlLink[];
  /** 这段文字在网页上本来是隐藏的。 */
  hiddenOnly: boolean;
}

export interface RenderedSection extends RenderedText {
  /** 有内容却没取到，上面的文字不全。不能当成「没有写」。 */
  lost: boolean;
}

/**
 * 把一段正文变成文字。优先用网页版：那才是人在邮箱里看到的样子。
 * 纯文字版常常缺表格和链接，也可能和网页版内容不一致。
 */
export function renderSection(section: BodySection, parts: Map<string, Buffer>, options: { partial: boolean }): RenderedSection {
  const isLost = (part: PartInfo | undefined): boolean => part !== undefined && part.size > 0 && !parts.get(part.part)?.length;
  const html = section.html ? renderHtml(section.html, parts.get(section.html.part), options.partial) : null;
  if (html && html.text && !html.hiddenOnly) return { ...html, lost: false };
  const plain = section.plain ? renderPlain(section.plain, parts.get(section.plain.part), options.partial) : '';
  if (plain) return { text: plain, links: html?.links ?? [], hiddenOnly: false, lost: isLost(section.html) };
  return { ...(html ?? { text: '', links: [], hiddenOnly: false }), lost: isLost(section.html) || isLost(section.plain) };
}

export function decodeText(part: PartInfo, content: Buffer | undefined, partial: boolean): string {
  if (!content || content.length === 0) return '';
  const bytes = decodeTransfer(content, part.encoding);
  let charset = part.charset;
  if (!charset && part.type === 'text/html') {
    charset = /<meta[^>]{0,200}charset\s*=\s*["']?([\w-]{2,30})/i.exec(bytes.subarray(0, 4096).toString('latin1'))?.[1];
  }
  return decodeBytes(bytes, charset, { partial });
}

function renderHtml(part: PartInfo, content: Buffer | undefined, partial: boolean): RenderedText | null {
  const html = decodeText(part, content, partial);
  return html ? htmlToText(html) : null;
}

function renderPlain(part: PartInfo, content: Buffer | undefined, partial: boolean): string {
  let text = decodeText(part, content, partial);
  if (part.flowed) text = unwrapFlowed(text, part.delSp);
  // QQ 邮箱生成的纯文字版里会残留网页的空格写法
  return tidyText(stripInvisible(text.replace(/&nbsp;/g, ' ')));
}

/** 服务器有没有给出信头。正常的回答至少有一个空行；没给时可能是空的，也可能是 NIL。 */
export const hasHeaders = (message: FetchMessageObject): boolean => (message.headers?.length ?? 0) > 0;

/** 没有信头就不知道是谁写的、主题是什么，不能当成「没有主题的信」。 */
export function requireHeaders(message: FetchMessageObject): void {
  if (!hasHeaders(message)) throw new MailError('mail_error', '这封邮件的主题和收发件人没能读出来，请再试一次。如果一直这样，用 check_connection 检查连接。');
}

export interface PartRequest {
  key: string;
  maxLength: number;
}

/**
 * 批量取正文片段。每封信要取的分段号可能不同，相同的合并成一条命令。
 * 返回 uid → 分段内容。
 */
export async function fetchParts(client: ImapFlow, wanted: Map<number, PartRequest[]>): Promise<Map<number, Map<string, Buffer>>> {
  const groups = new Map<string, { uids: number[]; parts: PartRequest[] }>();
  for (const [uid, parts] of wanted) {
    if (parts.length === 0) continue;
    const key = parts.map((part) => `${part.key}:${part.maxLength}`).join(',');
    const group = groups.get(key);
    if (group) group.uids.push(uid);
    else groups.set(key, { uids: [uid], parts });
  }
  const result = new Map<number, Map<string, Buffer>>();
  for (const { uids, parts } of groups.values()) {
    const messages = await client.fetchAll(
      uids.join(','),
      { uid: true, bodyParts: parts.map((part) => ({ key: part.key, start: 0, maxLength: part.maxLength })) },
      { uid: true },
    );
    for (const message of messages) {
      const content = new Map<string, Buffer>();
      for (const part of parts) {
        const value = message.bodyParts?.get(part.key.toLowerCase());
        // 有的服务器不理会「只取前面一段」的要求，这里再截一次
        if (value) content.set(part.key, value.subarray(0, part.maxLength));
      }
      if (content.size > 0) result.set(message.uid, content);
    }
  }
  return result;
}

/** 服务器记录的到达时间；没有时用信头里的日期。 */
export function messageDate(message: Pick<FetchMessageObject, 'internalDate'>, dateHeader: string | undefined): Date | null {
  const received = message.internalDate instanceof Date ? message.internalDate : null;
  if (received && !Number.isNaN(received.getTime()) && received.getTime() > 0) return received;
  const sent = dateHeader ? new Date(dateHeader.slice(0, 200).replace(/\([^()]*\)/g, '')) : null;
  return sent && !Number.isNaN(sent.getTime()) ? sent : null;
}
