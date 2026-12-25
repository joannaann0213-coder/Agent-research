import type { FetchMessageObject, ImapFlow } from 'imapflow';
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

/**
 * 把一段正文变成文字。优先用网页版：那才是人在邮箱里看到的样子。
 * 纯文字版常常缺表格和链接，也可能和网页版内容不一致。
 */
export function renderSection(section: BodySection, parts: Map<string, Buffer>, options: { partial: boolean }): RenderedText {
  const html = section.html ? renderHtml(section.html, parts.get(section.html.part), options.partial) : null;
  if (html && html.text && !html.hiddenOnly) return html;
  const plain = section.plain ? renderPlain(section.plain, parts.get(section.plain.part), options.partial) : '';
  if (plain) return { text: plain, links: html?.links ?? [], hiddenOnly: false };
  return html ?? { text: '', links: [], hiddenOnly: false };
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
