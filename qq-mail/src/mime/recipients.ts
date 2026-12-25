import { LIMITS } from '../constants.ts';
import { MailError } from '../errors.ts';
import { decodeWords, type MailAddress } from './headers.ts';
import { oneLine, trimChars } from './text.ts';

/**
 * 写信时的收件人。读信用的解析库会尽量猜：两个地址没隔开时，后一个被当成名字；
 * 「张三, 李四 <b@qq.com>」里的张三会并进李四的名字。显示时无所谓，
 * 发信时就会有人悄悄收不到，或者多发给一个人。所以这里自己逐个字读，拿不准的不猜，都指出来。
 */

const ADDRESS = /^[\w.!#$%&'*+/=?^`{|}~-]+@(?:[\p{L}\p{N}_-]+\.)+(?:[a-z][a-z0-9-]+|(?:(?![a-z])\p{L}){2,})$/iu;

/** 能不能往这个地址发信。 */
export const isValidAddress = (address: string): boolean => address.length <= 254 && ADDRESS.test(address);

const MAX_CHARS = 20_000;

/** 把「张三 <a@qq.com>；b@163.com」这样的写法拆开并检查。 */
export function parseRecipients(input: string | string[] | undefined, label: string): MailAddress[] {
  const values = (Array.isArray(input) ? input : [input ?? '']).filter((value) => value.trim() !== '');
  const quote = (text: string): string => `${label}里的「${oneLine(text).slice(0, 80)}」`;
  const invalid = (text: string): MailError => new MailError('invalid_input', `${quote(text)}不是有效的邮箱地址，请写完整地址，例如 name@example.com。名字里有逗号时要给名字加双引号。`);
  const result: MailAddress[] = [];
  for (const value of values) {
    // 中文标点也当作分隔符，但引号里的名字不动。
    const normalized = value.replace(/"[^"]*"|[，；、\r\n]/g, (part) => (part.startsWith('"') ? part : ',')).replace(/＜/g, '<').replace(/＞/g, '>');
    const segments = readSegments(normalized);
    // 「undisclosed-recipients:;」这种空的组不算写错
    if (segments.length === 0 && !normalized.includes(':')) throw invalid(value);
    for (const { source, people, problem } of segments) {
      if (problem === 'no-address') throw invalid(source);
      if (problem === 'mixed' || people.length > 1) throw new MailError('invalid_input', `${quote(source)}不止一个地址，请用逗号隔开，或者分成几项写。`);
      for (const { name, address } of people) {
        if (!isValidAddress(address)) throw invalid(address);
        result.push({ name: name.slice(0, 100), address });
      }
    }
  }
  return result;
}

/**
 * 草稿里的收件人。草稿可能是在别处写的：没隔开、但看得清楚的几个地址都算收件人；
 * 看不出地址是哪个的放进 unclear，由用户决定。
 */
export function draftRecipients(values: string[]): { list: MailAddress[]; unclear: string[] } {
  const segments = values.flatMap(readSegments);
  return {
    list: segments.flatMap((segment) => segment.people),
    unclear: segments.filter((segment) => segment.problem).map((segment) => oneLine(decodeWords(segment.source)).slice(0, 80)),
  };
}

/** 两个分隔符之间的一段，通常是一个人。 */
interface Segment {
  source: string;
  /** 有问题时是空的。 */
  people: MailAddress[];
  /** no-address：没有地址；mixed：名字里又夹着别的地址，分不清是名字还是另一个收件人。 */
  problem: 'no-address' | 'mixed' | null;
}

interface Part {
  /** quoted 是引号或编码字里的，note 是括号里的备注，angle 是尖括号里的地址。 */
  kind: 'word' | 'quoted' | 'note' | 'angle';
  text: string;
}

const ENCODED = /=\?[^?\s]{1,60}\?[bq]\?[^?]{0,300}\?=/iy;
const WORD = /[^\s"(),;:<>]+/y;

function readSegments(source: string): Segment[] {
  if (source.length > MAX_CHARS) throw new MailError('invalid_input', `收件人写得太长了，一次最多 ${LIMITS.recipientsMax} 个收件人。`);
  const segments: Segment[] = [];
  let parts: Part[] = [];
  let start = 0;
  let i = 0;
  const finish = (): void => {
    const people = peopleIn(parts);
    if (typeof people === 'string') segments.push({ source: source.slice(start, i).trim(), people: [], problem: people });
    else if (people.length > 0) segments.push({ source: source.slice(start, i).trim(), people, problem: null });
    parts = [];
    start = i + 1;
  };
  while (i < source.length) {
    const char = source[i]!;
    const close = char === '"' || char === '(' || char === '<' ? closing(source, i) : -1;
    if (close !== -1) {
      const text = source.slice(i + 1, close);
      parts.push(char === '"' ? { kind: 'quoted', text: text.replace(/\\(.)/g, '$1') } : { kind: char === '(' ? 'note' : 'angle', text });
      i = close + 1;
      continue;
    }
    if (char === ',' || char === ';') finish();
    // 「同事: a@x.com, b@x.com;」是一组人，冒号前是组名
    else if (char === ':' && !parts.some((part) => part.kind === 'angle' || looksLikeAddress(part))) parts = [];
    ENCODED.lastIndex = WORD.lastIndex = i;
    const encoded = ENCODED.exec(source);
    const text = encoded?.[0] ?? WORD.exec(source)?.[0];
    if (text) parts.push({ kind: encoded ? 'quoted' : 'word', text });
    i += text?.length ?? 1;
  }
  finish();
  return segments;
}

/** 引号、括号、尖括号在哪里结束；没有结束时返回 -1，当作普通字符略过。只往后看一段，免得一长串括号越看越慢。 */
function closing(source: string, start: number): number {
  const open = source[start];
  const end = Math.min(source.length, start + 1000);
  let depth = 0;
  for (let i = start + 1; i < end; i++) {
    const char = source[i];
    if (open === '<') {
      if (char === '>') return i;
      if (char === '<') return -1;
    } else if (char === '\\') i++;
    else if (open === '"') {
      if (char === '"') return i;
    } else if (char === '(') depth++;
    else if (char === ')' && depth-- === 0) return i;
  }
  return -1;
}

const addressOf = (part: Part): string => (part.kind === 'word' ? part.text : decodeWords(part.text).trim().replace(/^mailto:/i, ''));
const looksLikeAddress = (part: Part): boolean => /^[^\s@]+@[^\s@]+$/.test(addressOf(part));

/** 认得的写法：「名字 <地址>」「地址」「名字 地址」「地址 (名字)」，以及它们没隔开、一个接一个。 */
function peopleIn(parts: Part[]): MailAddress[] | 'no-address' | 'mixed' {
  const people: MailAddress[] = [];
  let pending: Part[] = [];
  const add = (address: string): void => {
    people.push({ name: nameOf(pending, address), address });
    pending = [];
  };
  const lastAngle = parts.findLastIndex((part) => part.kind === 'angle');
  for (const part of parts.slice(0, lastAngle + 1)) {
    if (part.kind !== 'angle') {
      pending.push(part);
      continue;
    }
    const address = addressOf(part);
    if (!address) return 'no-address';
    // 名字整个就是一个地址，比如 info@old.com <billing@new.com>，只有后面那个是收件人；
    // 名字里除了地址还有别的字，比如 a@x.com 李四 <b@x.com>，多半是漏了逗号
    const words = pending.filter((item) => item.kind !== 'note');
    if (words.length > 1 && words.some((item) => item.kind === 'word' && looksLikeAddress(item) && /@.*\./.test(item.text))) return 'mixed';
    add(address);
  }
  const rest = parts.slice(lastAngle + 1);
  // 地址写在引号里的，没有别的地址时才算
  const kind = people.length === 0 && !rest.some((part) => part.kind === 'word' && looksLikeAddress(part)) ? 'quoted' : 'word';
  for (const part of rest) {
    if (part.kind === kind && looksLikeAddress(part)) add(addressOf(part));
    else pending.push(part);
  }
  // 剩下的是写在地址后面的名字，或者一个没有地址的人
  const last = people.at(-1);
  if (last && !last.name) last.name = nameOf(pending, last.address);
  else if (pending.some((part) => (part.kind === 'note' ? part.text.includes('@') : nameOf([part], '') !== ''))) return 'no-address';
  return people;
}

function nameOf(parts: Part[], address: string): string {
  const words = parts.filter((part) => part.kind !== 'note');
  const text = (words.length > 0 ? words : parts).map((part) => part.text).join(' ');
  const name = trimChars(oneLine(decodeWords(text)), /["'\s]/);
  return name === address ? '' : name;
}
