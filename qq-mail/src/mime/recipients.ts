import { LIMITS } from '../constants.ts';
import { MailError } from '../errors.ts';
import { decodeWords, type MailAddress } from './headers.ts';
import { oneLine, trimChars } from './text.ts';

/**
 * 写信时的收件人。读信用的解析库会尽量猜：两个地址没隔开时，后一个被当成名字；
 * 「张三, 李四 <b@qq.com>」里的张三会并进李四的名字。显示时无所谓，
 * 发信时就会有人悄悄收不到，所以这里自己逐个字读，拿不准的都指出来。
 */

const ADDRESS = /^[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[^\s@<>()[\]\\,;:"'，；。]+\.[^\s@<>()[\]\\,;:"'，；。]{2,}$/;
const MAX_CHARS = 20_000;

/** 把「张三 <a@qq.com>；b@163.com」这样的写法拆开并检查。 */
export function parseRecipients(input: string | string[] | undefined, label: string): MailAddress[] {
  const values = (Array.isArray(input) ? input : [input ?? '']).filter((value) => value.trim() !== '');
  const result: MailAddress[] = [];
  const bad = (text: string): MailError => new MailError('invalid_input', `${label}里的「${oneLine(text).slice(0, 80)}」不是有效的邮箱地址，请写完整地址，例如 name@example.com。名字里有逗号时要给名字加双引号。`);
  for (const value of values) {
    // 中文标点也当作分隔符，但引号里的名字不动。
    const normalized = value.replace(/"[^"]*"|[，；、\r\n]/g, (part) => (part.startsWith('"') ? part : ',')).replace(/＜/g, '<').replace(/＞/g, '>');
    const { people, joined } = readPeople(normalized);
    const nameless = people.find((person) => !person.address);
    if (nameless) throw bad(nameless.name);
    // 「undisclosed-recipients:;」这种空的组不算写错
    if (people.length === 0 && !normalized.includes(':')) throw bad(value);
    if (joined) throw new MailError('invalid_input', `${label}里的「${oneLine(value).slice(0, 80)}」不止一个地址，请用逗号隔开，或者分成几项写。`);
    for (const { name, address } of people) {
      if (address.length > 254 || !ADDRESS.test(address) || /@[.-]|[.-]$|@.*\.\./.test(address)) throw bad(address);
      result.push({ name: name.slice(0, 100), address });
    }
  }
  return result;
}

/**
 * 草稿里的收件人。草稿可能是在别处写的：没隔开的几个地址都算收件人，
 * 只有名字没有地址的单独列出来。
 */
export function draftRecipients(values: string[]): { list: MailAddress[]; nameless: string[] } {
  const people = values.flatMap((value) => readPeople(value).people);
  return { list: people.filter((person) => person.address), nameless: people.filter((person) => !person.address).map((person) => person.name) };
}

interface Part {
  /** note 是括号里的备注，angle 是尖括号里的地址。 */
  kind: 'word' | 'quoted' | 'note' | 'angle';
  text: string;
}

const isAddress = (text: string): boolean => /^[^\s@]+@[^\s@]+$/.test(text);
const ENCODED = /=\?[^?\s]{1,60}\?[bq]\?[^?]{0,300}\?=/iy;
const WORD = /[^\s"(),;:<>]+/y;

/** 从头到尾读一遍。没有地址的人 address 是空的；joined 表示有两个地址写在一起、中间没隔开。 */
function readPeople(source: string): { people: MailAddress[]; joined: boolean } {
  if (source.length > MAX_CHARS) throw new MailError('invalid_input', `收件人写得太长了，一次最多 ${LIMITS.recipientsMax} 个收件人。`);
  const people: MailAddress[] = [];
  let joined = false;
  let parts: Part[] = [];
  const finish = (): void => {
    const found = peopleIn(parts);
    joined ||= found.length > 1;
    people.push(...found);
    parts = [];
  };
  for (let i = 0; i < source.length; ) {
    const char = source[i]!;
    const closed = char === '"' || char === '(' || char === '<' ? closing(source, i) : -1;
    if (closed !== -1) {
      const text = source.slice(i + 1, closed);
      parts.push(char === '"' ? { kind: 'quoted', text: text.replace(/\\(.)/g, '$1') } : { kind: char === '(' ? 'note' : 'angle', text });
      i = closed + 1;
      continue;
    }
    if (char === ',' || char === ';') finish();
    // 「同事: a@x.com, b@x.com;」是一组人，冒号前是组名
    else if (char === ':' && !parts.some((part) => part.kind === 'angle' || isAddress(part.text))) parts = [];
    const pattern = source.startsWith('=?', i) ? ENCODED : WORD;
    pattern.lastIndex = i;
    let match = pattern.exec(source);
    if (!match && pattern === ENCODED) {
      WORD.lastIndex = i;
      match = WORD.exec(source);
    }
    if (match) parts.push({ kind: 'word', text: match[0] });
    i += match ? match[0].length : 1;
  }
  finish();
  return { people, joined };
}

/** 引号、括号、尖括号在哪里结束；没有结束时返回 -1，当作普通字符略过。 */
function closing(source: string, start: number): number {
  const open = source[start];
  let depth = 0;
  for (let i = start + 1; i < source.length; i++) {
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

/** 两个分隔符之间通常是一个人：「名字 <地址>」「地址」「名字 地址」「地址 (名字)」。 */
function peopleIn(parts: Part[]): MailAddress[] {
  const people: MailAddress[] = [];
  let pending: Part[] = [];
  const add = (address: string): void => {
    people.push({ name: nameOf(pending, address), address });
    pending = [];
  };
  // 尖括号前面的都是名字，哪怕长得像地址：info@old.com <billing@new.com> 只有一个收件人
  const rest = parts.slice(parts.findLastIndex((part) => part.kind === 'angle') + 1);
  for (const part of parts.slice(0, parts.length - rest.length)) {
    if (part.kind !== 'angle') pending.push(part);
    else if (part.text.trim()) add(part.text.trim().replace(/^mailto:/i, ''));
  }
  const bareKind = people.length === 0 && !rest.some((part) => part.kind === 'word' && isAddress(part.text)) ? 'quoted' : 'word';
  for (const part of rest) {
    if (part.kind === bareKind && isAddress(part.text.trim())) add(part.text.trim());
    else pending.push(part);
  }
  // 剩下的是写在地址后面的名字，或者一个没有地址的人
  const last = people.at(-1);
  const name = nameOf(pending, last?.address ?? '');
  if (last && !last.name) last.name = name;
  else if (name && pending.some((part) => part.kind !== 'note')) people.push({ name, address: '' });
  return people;
}

function nameOf(parts: Part[], address: string): string {
  const words = parts.filter((part) => part.kind !== 'note');
  const text = (words.length > 0 ? words : parts).map((part) => part.text).join(' ');
  const name = trimChars(oneLine(decodeWords(text)), /["'\s]/);
  return name === address ? '' : name;
}
