import { addressParser } from 'postal-mime';
import { decodeBytes, decodeQuotedPrintable } from './charset.ts';
import { trimChars } from './text.ts';

export interface MailAddress {
  name: string;
  address: string;
}

export type Headers = Map<string, string[]>;

/** 解析一段原始信头。值已还原折行，但还没解码 =?gbk?B?...?= 这类编码字。 */
export function parseHeaders(raw: Uint8Array | undefined): Headers {
  const headers: Headers = new Map();
  if (!raw || raw.length === 0) return headers;

  let line: Buffer[] = [];
  const buffer = Buffer.from(raw.buffer, raw.byteOffset, raw.byteLength);
  const flush = (): void => {
    if (line.length === 0) return;
    const text = decodeBytes(Buffer.concat(line)).replace(/\r?\n[ \t]*/g, ' ').trim();
    line = [];
    const colon = text.indexOf(':');
    if (colon <= 0) return;
    const key = text.slice(0, colon).trim().toLowerCase();
    const value = text.slice(colon + 1).trim();
    const existing = headers.get(key);
    if (existing) existing.push(value);
    else headers.set(key, [value]);
  };

  let start = 0;
  while (start < buffer.length) {
    let end = buffer.indexOf(0x0a, start);
    if (end === -1) end = buffer.length - 1;
    const segment = buffer.subarray(start, end + 1);
    const first = segment[0];
    if (first === 0x0a || (first === 0x0d && segment[1] === 0x0a)) break; // 空行：信头结束
    if (first !== 0x20 && first !== 0x09) flush();
    line.push(segment);
    start = end + 1;
  }
  flush();
  return headers;
}

export function headerText(headers: Headers, key: string): string {
  return decodeWords(headers.get(key)?.[0] ?? '');
}

const ENCODED_WORD = /=\?([^?\s]+)\?([BbQq])\?([^?]*)\?=/g;

/** 解码 RFC 2047 编码字，并正确拼接被拆到两个编码字里的半个汉字。 */
export function decodeWords(input: string): string {
  if (!input.includes('=?')) return input;

  let output = '';
  let last = 0;
  let pending: { charset: string; bytes: Buffer[]; base64Tail: string } | null = null;

  const flush = (): void => {
    if (!pending) return;
    if (pending.base64Tail) pending.bytes.push(Buffer.from(pending.base64Tail, 'base64'));
    output += decodeBytes(Buffer.concat(pending.bytes), pending.charset);
    pending = null;
  };

  for (const match of input.matchAll(ENCODED_WORD)) {
    const between = input.slice(last, match.index);
    const charset = match[1]!.split('*', 1)[0]!.toLowerCase();
    const isBase64 = match[2]!.toUpperCase() === 'B';
    const text = match[3]!;

    // 两个编码字之间只有空白时，空白不算内容；字符集也相同就按字节接起来再解码。
    if (between.trim() !== '' || !pending || pending.charset !== charset) {
      flush();
      if (between.trim() !== '' || last === 0) output += between;
      pending = { charset, bytes: [], base64Tail: '' };
    }
    if (isBase64) {
      const joined: string = pending.base64Tail + text.replace(/[^A-Za-z0-9+/=]/g, '');
      // 有的客户端把一段 base64 从中间截成两个编码字，凑不够 4 位的留给下一段。
      const usable: number = joined.endsWith('=') ? joined.length : joined.length - (joined.length % 4);
      pending.bytes.push(Buffer.from(joined.slice(0, usable), 'base64'));
      pending.base64Tail = joined.slice(usable);
    } else {
      if (pending.base64Tail) {
        pending.bytes.push(Buffer.from(pending.base64Tail, 'base64'));
        pending.base64Tail = '';
      }
      pending.bytes.push(decodeQuotedPrintable(Buffer.from(text.replace(/_/g, ' '), 'latin1')));
    }
    last = match.index + match[0].length;
  }
  flush();
  return output + input.slice(last);
}

export function parseAddresses(value: string | undefined): MailAddress[] {
  if (!value) return [];
  const result: MailAddress[] = [];
  try {
    for (const entry of addressParser(value, { flatten: true })) {
      const address = decodeWords(entry.address ?? '').trim();
      const name = trimChars(decodeWords(entry.name ?? ''), /["']/).trim();
      if (address || name) result.push({ name: name === address ? '' : name, address });
    }
  } catch {
    // 收件人写得不合规时，至少把原文留给用户看。
    const text = decodeWords(value).trim();
    if (text) result.push({ name: text.slice(0, 200), address: '' });
  }
  return result;
}

export function headerAddresses(headers: Headers, key: string): MailAddress[] {
  return (headers.get(key) ?? []).flatMap((value) => parseAddresses(value));
}

export function formatAddress({ name, address }: MailAddress): string {
  if (!name) return address;
  if (!address) return name;
  return `${name} <${address}>`;
}

export function formatAddresses(list: MailAddress[], max = 20): string {
  const shown = list.slice(0, max).map(formatAddress).join(', ');
  return list.length > max ? `${shown} 等 ${list.length} 人` : shown;
}

/** 取出 <...> 形式的 Message-ID 列表（References、In-Reply-To 都适用）。 */
export function parseMessageIds(value: string | undefined): string[] {
  if (!value) return [];
  return [...new Set(value.match(/<[^<>\s]+>/g) ?? [])];
}

const SUBJECT_PREFIX =
  /^\s*(?:(?:re|fw|fwd|aw|wg|sv|vs|ref|回复|回覆|答复|答覆|转发|轉發|轉寄|转寄)\s*(?:[\[(（]\s*\d+\s*[\])）]\s*)?[:：]|\[(?:回复|转发)\])\s*/i;

/** 主题带「回复：」「Fwd:」这类前缀。 */
export const hasAnswerPrefix = (subject: string): boolean => SUBJECT_PREFIX.test(subject);

/** 去掉「回复：」「Re:」「转发：」等前缀，用来判断是不是同一个话题。 */
export function baseSubject(subject: string): string {
  let value = subject.normalize('NFKC').trim();
  for (let i = 0; i < 20; i++) {
    const next = value.replace(SUBJECT_PREFIX, '');
    if (next === value) break;
    value = next;
  }
  return value.replace(/\s+/g, ' ').trim();
}
