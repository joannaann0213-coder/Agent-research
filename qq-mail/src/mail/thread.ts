import type { FetchMessageObject, ImapFlow } from 'imapflow';
import { LIMITS } from '../constants.ts';
import { baseSubject, hasAnswerPrefix, type Headers, headerAddresses, headerText, parseHeaders, parseMessageIds } from '../mime/headers.ts';
import { ShownText, splitHistory } from '../mime/text.ts';
import { hasHeaders, messageDate, requireHeaders } from './body.ts';
import { openFolder, providerOf } from './client.ts';
import { type Folder, folderByPath, folderByRole } from './folders.ts';
import { decodeId, messageGone, openMessageFolder, validityOf } from './ids.ts';
import { loadBody, type LoadedMessage } from './read.ts';

export interface ThreadMessage extends LoadedMessage {
  /** 省略了下面引用的历史内容。只在它和前面列出的某一封完全一样时才省略。 */
  historyRemoved: boolean;
}

export interface Thread {
  subject: string;
  messages: ThreadMessage[];
  /** 对话太长时，没有列出的较早邮件数量。 */
  omitted: number;
  /** 这些文件夹里有邮件没能读出来，对话可能没列全。 */
  unreadable: string[];
}

const FIELDS = ['subject', 'from', 'to', 'cc', 'bcc', 'reply-to', 'date', 'message-id', 'in-reply-to', 'references'];
const SUBJECT_WINDOW_MS = 90 * 86_400_000;

interface Candidate {
  folder: Folder;
  uidValidity: string;
  message: FetchMessageObject;
  headers: Headers;
  id: string;
  links: string[];
  subject: string;
  isReply: boolean;
  people: Set<string>;
  date: Date | null;
}

/**
 * 把和这封信有关的往来邮件找出来。IMAP 没有「对话」这个概念，
 * 所以在收件箱、已发送和它所在的文件夹里，按邮件头的引用关系和主题自己拼。
 */
export async function loadThread(client: ImapFlow, id: string, options: { self: string; maxMessages?: number }): Promise<Thread> {
  const ref = decodeId(id, providerOf(client));
  const mailbox = await openMessageFolder(client, ref, { readOnly: true });
  const message = await client.fetchOne(String(ref.uid), { uid: true, flags: true, internalDate: true, headers: FIELDS }, { uid: true });
  if (!message || message.uid !== ref.uid) throw messageGone();
  requireHeaders(message);
  const own = await folderByPath(client, ref.folder);
  const base = toCandidate(own, ref.uidValidity, message);

  const folders = [own, await folderByRole(client, 'inbox'), await folderByRole(client, 'sent')].filter((folder, index, list): folder is Folder => folder !== undefined && list.findIndex((item) => item?.path === folder.path) === index);
  const candidates: Candidate[] = [base];
  const unreadable: string[] = [];
  for (const folder of folders) {
    const opened = folder === own ? mailbox : await openFolder(client, folder.path, { readOnly: true });
    if (opened.exists === 0) continue;
    const center = folder === own ? message.seq : await seqNear(client, opened.exists, base.date);
    const half = LIMITS.threadScanPerFolder / 2;
    const high = Math.min(opened.exists, Math.max(center + half, LIMITS.threadScanPerFolder));
    const low = Math.max(1, high - LIMITS.threadScanPerFolder + 1);
    const messages = await client.fetchAll(`${low}:${high}`, { uid: true, flags: true, internalDate: true, headers: FIELDS });
    const usable = messages.filter((item) => item.uid > 0 && hasHeaders(item));
    if (new Set(usable.map((item) => item.seq)).size < high - low + 1) unreadable.push(folder.label);
    for (const item of usable) if (folder !== own || item.uid !== ref.uid) candidates.push(toCandidate(folder, validityOf(opened), item));
  }

  const linked = link(base, candidates, options.self.toLowerCase());
  const max = options.maxMessages ?? LIMITS.threadMaxMessages;
  let chosen = linked;
  if (linked.length > max) {
    chosen = linked.slice(-max);
    if (!chosen.includes(base)) chosen = [base, ...linked.slice(-(max - 1))];
  }

  const loaded = new Map<Candidate, LoadedMessage>();
  for (const folder of folders) {
    const items = chosen.filter((item) => item.folder.path === folder.path);
    if (items.length === 0) continue;
    await openFolder(client, folder.path, { readOnly: true });
    const structures = await client.fetchAll(items.map((item) => item.message.uid).join(','), { uid: true, bodyStructure: true }, { uid: true });
    const byUid = new Map(structures.map((item) => [item.uid, item.bodyStructure]));
    for (const item of items) {
      const bodyStructure = byUid.get(item.message.uid);
      const result = await loadBody(
        client,
        { ref: { folder: folder.path, uidValidity: item.uidValidity, uid: item.message.uid }, folder, message: { ...item.message, ...(bodyStructure ? { bodyStructure } : {}) } },
        { maxBodyBytes: 300_000 },
      );
      loaded.set(item, result);
    }
  }

  const messages: ThreadMessage[] = [];
  const shown = new ShownText();
  for (const item of chosen) {
    const message = loaded.get(item);
    if (!message) continue;
    const { own, history } = splitHistory(message.text);
    const historyRemoved = history !== '' && shown.covers(history);
    messages.push({ ...message, text: historyRemoved ? own : message.text, historyRemoved });
    shown.add(message.text);
  }
  return { subject: baseSubject(base.subject) || base.subject, messages, omitted: linked.length - chosen.length, unreadable };
}

function toCandidate(folder: Folder, uidValidity: string, message: FetchMessageObject): Candidate {
  const headers = parseHeaders(message.headers);
  const subject = headerText(headers, 'subject');
  const links = [...parseMessageIds(headers.get('references')?.[0]), ...parseMessageIds(headers.get('in-reply-to')?.[0])];
  return {
    folder,
    uidValidity,
    message,
    headers,
    id: parseMessageIds(headers.get('message-id')?.[0])[0] ?? '',
    links,
    subject,
    isReply: links.length > 0 || hasAnswerPrefix(subject),
    people: new Set(['from', 'to', 'cc'].flatMap((key) => headerAddresses(headers, key)).map((item) => item.address.toLowerCase()).filter(Boolean)),
    date: messageDate(message, headers.get('date')?.[0]),
  };
}

function link(base: Candidate, candidates: Candidate[], self: string): Candidate[] {
  const linked = new Set<Candidate>([base]);
  const known = new Set<string>([base.id, ...base.links].filter(Boolean));
  const people = new Set([...base.people].filter((address) => address !== self));
  const subject = baseSubject(base.subject).toLowerCase();
  const baseTime = base.date?.getTime();

  const related = (item: Candidate): boolean => {
    if ((item.id && known.has(item.id)) || item.links.some((value) => known.has(value))) return true;
    // 有的邮箱回信时不带引用关系，就看主题：主题相同、其中有回复标记、有共同的收发件人、时间相近
    if (subject.length < 2 || baseSubject(item.subject).toLowerCase() !== subject) return false;
    if (!item.isReply && !base.isReply) return false;
    if (baseTime !== undefined && item.date && Math.abs(item.date.getTime() - baseTime) > SUBJECT_WINDOW_MS) return false;
    return people.size === 0 || [...item.people].some((address) => people.has(address));
  };

  for (let changed = true, round = 0; changed && round < 20; round++) {
    changed = false;
    for (const item of candidates) {
      if (linked.has(item) || !related(item)) continue;
      linked.add(item);
      for (const value of [item.id, ...item.links]) if (value) known.add(value);
      changed = true;
    }
  }

  // 同一封信可能同时在收件箱和已发送里（比如抄送给自己），只留一份
  const seen = new Set<string>(base.id ? [base.id] : []);
  return [...linked]
    .filter((item) => {
      if (item === base || !item.id) return true;
      if (seen.has(item.id)) return false;
      seen.add(item.id);
      return true;
    })
    .sort((a, b) => (a.date?.getTime() ?? 0) - (b.date?.getTime() ?? 0));
}

/** 找到某个时间前后的邮件大约在第几封。 */
async function seqNear(client: ImapFlow, exists: number, date: Date | null): Promise<number> {
  if (!date || exists <= LIMITS.threadScanPerFolder) return exists;
  let low = 1;
  let high = exists;
  for (let round = 0; round < 2 && high - low > 100; round++) {
    const step = Math.ceil((high - low) / 40);
    const points: number[] = [];
    for (let seq = low; seq < high; seq += step) points.push(seq);
    points.push(high);
    const rows = (await client.fetchAll(points.join(','), { internalDate: true })).sort((a, b) => a.seq - b.seq);
    let below = low;
    for (const row of rows) if (row.internalDate instanceof Date && row.internalDate.getTime() <= date.getTime()) below = Math.max(below, row.seq);
    low = below;
    high = Math.min(exists, below + step);
  }
  return high;
}
