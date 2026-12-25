import type { FetchMessageObject, ImapFlow } from 'imapflow';
import { LIMITS } from '../constants.ts';
import { MailError } from '../errors.ts';
import { type Headers, headerAddresses, headerText, type MailAddress, parseHeaders } from '../mime/headers.ts';
import { describeLayout, isEmptyLayout, type MessageLayout } from '../mime/structure.ts';
import { foldForMatch, oneLine, splitHistory, truncate } from '../mime/text.ts';
import { labelOf, type Owner } from '../providers.ts';
import { fetchParts, hasHeaders, messageDate, type PartRequest, renderSection } from './body.ts';
import { openFolder, ownerOf } from './client.ts';
import { type Folder, folderByPath, listFolders, resolveFolder, searchableFolders } from './folders.ts';
import { belongsTo, encodeId, markOf, validityOf } from './ids.ts';
import { parseDate } from './time.ts';

/**
 * 搜索。
 *
 * QQ 邮箱服务器自带的文字搜索不可靠（会漏掉，也会把所有邮件都返回），所以这里从新到旧
 * 分批取信头，在本地比对。服务器搜索只用来找未读和星标，而且会抽查核对，对不上就改为逐封看。
 */
export interface SearchCriteria {
  query: string;
  from: string;
  to: string;
  subject: string;
  after: string;
  before: string;
  unread: boolean | null;
  starred: boolean | null;
  hasAttachment: boolean | null;
  /** 文件夹名或 all。 */
  folder: string;
  searchBody: boolean;
}

export const EMPTY_CRITERIA: SearchCriteria = {
  query: '', from: '', to: '', subject: '', after: '', before: '', unread: null, starred: null, hasAttachment: null, folder: '', searchBody: false,
};

export interface SearchHit {
  id: string;
  folder: Folder;
  date: Date | null;
  subject: string;
  from: MailAddress[];
  to: MailAddress[];
  cc: MailAddress[];
  unread: boolean;
  starred: boolean;
  answered: boolean;
  /** 服务器没给出结构信息时是 null：不知道有没有附件。 */
  attachments: string[] | null;
  snippet: string;
}

export interface SearchResult {
  hits: SearchHit[];
  folders: Folder[];
  criteria: SearchCriteria;
  scanned: number;
  /** 服务器没给出信头或结构，没法判断的邮件数量。不能当作「没有」。 */
  unreadable: number;
  /** 所有文件夹都翻到头了。 */
  complete: boolean;
  /** 没翻完时，已经翻到的最早时间。 */
  reached: Date | null;
  cursor: string | null;
}

const HEADER_FIELDS = ['subject', 'from', 'to', 'cc', 'date'];
const DAY = 86_400_000;

interface Filter {
  terms: string[];
  from: string[];
  to: string[];
  subject: string[];
  after: number;
  before: number;
}

interface Found {
  message: FetchMessageObject;
  headers: Headers;
  date: Date | null;
  /** 还没取，或者服务器没给出可用的结构信息时是 null。 */
  layout: MessageLayout | null;
}

interface Position {
  uidValidity: string;
  /** 从 uid 小于它的邮件继续。 */
  uid: number;
  seq: number;
}

interface Budget {
  deadline: number;
  remaining: number;
  scanned: number;
  unreadable: number;
}

export async function searchMessages(
  client: ImapFlow,
  request: { criteria: SearchCriteria; limit: number; cursor?: string | undefined; timeZone: string },
): Promise<SearchResult> {
  const resume = request.cursor ? decodeCursor(request.cursor, ownerOf(client)) : null;
  const criteria = resume?.criteria ?? expandOperators(request.criteria);
  const filter = buildFilter(criteria, request.timeZone);
  const limit = Math.min(Math.max(1, request.limit), LIMITS.searchMaxResults);

  const folders = resume
    ? await Promise.all([...resume.positions.keys()].map((path) => folderByPath(client, path)))
    : isAll(criteria.folder)
      ? searchableFolders(await listFolders(client, { refresh: true }))
      : [await resolveFolder(client, criteria.folder || 'inbox')];

  const budget: Budget = {
    deadline: Date.now() + LIMITS.searchDeadlineMs,
    remaining: criteria.searchBody && filter.terms.length > 0 ? LIMITS.searchMaxScannedWithBody : LIMITS.searchMaxScanned,
    scanned: 0,
    unreadable: 0,
  };
  const scans = folders.map((folder) => new FolderScan(client, folder, criteria, filter, resume?.positions.get(folder.path) ?? null, limit));

  // 多个文件夹时，每次取「下一封可能最新」的那个文件夹，合起来就是按时间从新到旧。
  const picked: { scan: FolderScan; found: Found }[] = [];
  while (picked.length < limit) {
    let best: FolderScan | null = null;
    for (const scan of scans) if (scan.nextTime() > (best?.nextTime() ?? Number.NEGATIVE_INFINITY)) best = scan;
    if (!best) break;
    const found = best.buffer.shift();
    if (found) {
      picked.push({ scan: best, found });
      continue;
    }
    if (budget.remaining <= 0 || Date.now() > budget.deadline) break;
    await best.advance(budget);
  }
  // 时间用完时，别的文件夹里已经找到的也一并给出
  while (picked.length < limit) {
    const scan = scans.filter((item) => item.buffer.length > 0).sort((a, b) => time(b.buffer[0]!) - time(a.buffer[0]!))[0];
    if (!scan) break;
    picked.push({ scan, found: scan.buffer.shift()! });
  }

  const hits = await describe(client, picked);
  const open = scans.filter((scan) => !scan.finished());
  const reached = open.map((scan) => scan.reached).filter((value) => value !== null);
  return {
    hits,
    folders,
    criteria,
    scanned: budget.scanned,
    unreadable: budget.unreadable,
    complete: open.length === 0,
    reached: reached.length > 0 ? new Date(Math.max(...reached)) : null,
    cursor: open.length === 0 ? null : encodeCursor(criteria, open, ownerOf(client)),
  };
}

const isAll = (folder: string): boolean => ['all', '全部', '所有', '所有文件夹', '全部文件夹', 'any'].includes(folder.trim().toLowerCase());
const time = (found: Found): number => found.date?.getTime() ?? 0;

/** 一个文件夹里从新到旧翻看的进度。 */
class FolderScan {
  readonly buffer: Found[] = [];
  /** 已经翻到的时间，没翻过是 null。 */
  reached: number | null = null;
  private readonly client: ImapFlow;
  readonly folder: Folder;
  private readonly criteria: SearchCriteria;
  private readonly filter: Filter;
  private readonly start: Position | null;
  private readonly limit: number;
  private seqs: number[] | null = null;
  private index = 0;
  private uidValidity = '';
  private lowest: { uid: number; seq: number } | null = null;

  constructor(client: ImapFlow, folder: Folder, criteria: SearchCriteria, filter: Filter, start: Position | null, limit: number) {
    this.client = client;
    this.folder = folder;
    this.criteria = criteria;
    this.filter = filter;
    this.start = start;
    this.limit = limit;
  }

  get validity(): string {
    return this.uidValidity;
  }

  private get exhausted(): boolean {
    return this.seqs !== null && this.index >= this.seqs.length;
  }

  finished(): boolean {
    return this.exhausted && this.buffer.length === 0;
  }

  /** 下一封结果可能的最晚时间，用来决定先看哪个文件夹。 */
  nextTime(): number {
    if (this.buffer.length > 0) return time(this.buffer[0]!);
    if (this.exhausted) return Number.NEGATIVE_INFINITY;
    return this.reached ?? Number.MAX_VALUE;
  }

  /** 下次继续的位置；还没打开过的文件夹从头开始。 */
  position(): Position | null {
    const next = this.buffer[0]?.message;
    if (next) return { uidValidity: this.uidValidity, uid: next.uid + 1, seq: next.seq + 1 };
    if (this.lowest) return { uidValidity: this.uidValidity, ...this.lowest };
    return this.start;
  }

  async advance(budget: Budget): Promise<void> {
    if (this.seqs === null) await this.open();
    else if (!this.client.mailbox || this.client.mailbox.path !== this.folder.path) await openFolder(this.client, this.folder.path, { readOnly: true });
    if (this.exhausted) return;

    const batch = this.seqs!.slice(this.index, this.index + Math.min(this.batchSize(), budget.remaining));
    const messages = await this.client.fetchAll(toRange(batch), {
      uid: true,
      flags: true,
      internalDate: true,
      headers: HEADER_FIELDS,
    });
    this.index += batch.length;
    budget.remaining -= batch.length;
    budget.scanned += batch.length;

    const wanted = new Set(batch);
    // 服务器可能顺带报告别的邮件的变化，那些没有信头
    const usable = messages.filter((message) => wanted.has(message.seq) && message.uid > 0 && hasHeaders(message));
    budget.unreadable += batch.length - new Set(usable.map((message) => message.seq)).size;
    const found: Found[] = usable
      .filter((message) => message.uid < (this.lowest?.uid ?? Number.POSITIVE_INFINITY))
      .sort((a, b) => b.seq - a.seq)
      .map((message) => {
        const headers = parseHeaders(message.headers);
        return { message, headers, date: messageDate(message, headers.get('date')?.[0]), layout: null };
      });
    const last = found.at(-1);
    this.lowest = { uid: Math.min(last?.message.uid ?? Number.MAX_SAFE_INTEGER, this.lowest?.uid ?? this.start?.uid ?? 0xffffffff), seq: batch.at(-1)! };
    if (last?.date) this.reached = last.date.getTime();

    this.buffer.push(...(await this.select(found, budget)));
  }

  private batchSize(): number {
    const { filter, criteria } = this;
    if (criteria.searchBody && filter.terms.length > 0) return LIMITS.scanBatchWithBody;
    if (filter.terms.length + filter.from.length + filter.to.length + filter.subject.length > 0) return LIMITS.scanBatch;
    if (criteria.hasAttachment !== null) return 60;
    return this.limit + 5;
  }

  private async open(): Promise<void> {
    const mailbox = await openFolder(this.client, this.folder.path, { readOnly: true });
    this.uidValidity = validityOf(mailbox);
    let top = mailbox.exists;
    if (this.start) {
      if (this.start.uidValidity !== this.uidValidity) throw new MailError('invalid_input', '邮箱内容有变化，cursor 失效了。请重新搜索。');
      top = await seqBelowUid(this.client, Math.min(top, this.start.seq - 1), this.start.uid);
    }
    if (top <= 0) {
      this.seqs = [];
      return;
    }
    let seqs = await this.byFlags(top);
    const { after, before } = this.filter;
    if (Number.isFinite(after) || Number.isFinite(before)) {
      const inRange = await this.byDate(top);
      if (inRange) seqs = seqs ? seqs.filter((seq) => inRange.has(seq)) : [...inRange].sort((a, b) => b - a);
    }
    this.seqs = seqs ?? Array.from({ length: top }, (_, i) => top - i);
  }

  /** 用服务器搜索未读/星标，并用最新的一批邮件核对。对不上返回 null，改为逐封看。 */
  private async byFlags(top: number): Promise<number[] | null> {
    const { unread, starred } = this.criteria;
    if (unread !== true && starred !== true) return null;
    const result = await this.client.search({ ...(unread === true ? { seen: false } : {}), ...(starred === true ? { flagged: true } : {}) }, { strict: true }).catch((error: unknown) => {
      if ((error as { code?: string }).code === 'InvalidSearchResponse') return false;
      throw error;
    });
    if (!Array.isArray(result)) return null;
    const matched = new Set(result.filter((seq) => seq <= top));
    const sample = await this.client.fetchAll(`${Math.max(1, top - 99)}:${top}`, { flags: true });
    for (const message of sample) {
      if (!message.flags || message.seq > top) continue;
      const expected = (unread !== true || !message.flags.has('\\Seen')) && (starred !== true || message.flags.has('\\Flagged'));
      if (expected && !matched.has(message.seq)) return null;
    }
    return [...matched].sort((a, b) => b - a);
  }

  /**
   * 只看日期范围附近的邮件。先抽样取一些邮件的时间，圈出可能的区段；
   * 再加上服务器日期搜索的结果（有的旧邮件是后来移进来的，会夹在新邮件中间）。
   * 返回 null 表示这个文件夹不是按时间排的，要逐封看。
   */
  private async byDate(top: number): Promise<Set<number> | null> {
    if (top <= 400) return null;
    const from = this.filter.after - DAY;
    const until = this.filter.before + DAY;
    const step = Math.ceil(top / 150);
    const points: number[] = [];
    for (let seq = 1; seq < top; seq += step) points.push(seq);
    points.push(top);
    const sample = (await this.client.fetchAll(points.join(','), { internalDate: true }))
      .map((message) => ({ seq: message.seq, at: message.internalDate instanceof Date ? message.internalDate.getTime() : Number.NaN }))
      .filter((item) => !Number.isNaN(item.at) && item.seq <= top)
      .sort((a, b) => a.seq - b.seq);
    if (sample.length < points.length * 0.9 || sample[0]!.seq !== 1) return null;
    const disorder = sample.filter((item, i) => i > 0 && item.at < sample[i - 1]!.at - DAY).length;
    if (disorder > sample.length * 0.05) return null;

    const seqs = new Set<number>();
    for (let i = 0; i < sample.length; i++) {
      const a = sample[i]!;
      const b = sample[i + 1] ?? { seq: top, at: a.at };
      if (Math.max(a.at, b.at) < from || Math.min(a.at, b.at) > until) continue;
      for (let seq = a.seq; seq <= b.seq; seq++) seqs.add(seq);
    }
    const criteria: { since?: Date; before?: Date } = {};
    if (Number.isFinite(from)) criteria.since = new Date(from);
    if (Number.isFinite(until)) criteria.before = new Date(until + DAY);
    const hinted = await this.client.search(criteria).catch(() => false);
    // 结果太多说明服务器没理会日期条件，不采用
    if (Array.isArray(hinted) && hinted.length <= Math.max(seqs.size * 2, 400)) for (const seq of hinted) if (seq <= top) seqs.add(seq);
    return seqs;
  }

  private async select(found: Found[], budget: Budget): Promise<Found[]> {
    const { criteria, filter } = this;
    const candidates = found.filter((item) => matchesHeaders(item, criteria, filter));
    const byBody = criteria.searchBody && filter.terms.length > 0;
    let selected = candidates.filter((item) => byBody || matchesTerms(filter.terms, headerHaystack(item.headers)));
    if (selected.length === 0 || (criteria.hasAttachment === null && !byBody)) return selected;

    await loadLayouts(this.client, selected);
    if (criteria.hasAttachment !== null) {
      budget.unreadable += selected.filter((item) => item.layout === null).length;
      selected = selected.filter((item) => item.layout !== null && item.layout.attachments.length > 0 === criteria.hasAttachment);
    }
    if (!byBody) return selected;

    // 已经开始看的这一批要看完，时间不够也不能半途停下：翻过去的邮件不会再回头看
    const needBody = selected.filter((item) => !matchesTerms(filter.terms, headerHaystack(item.headers)));
    budget.unreadable += needBody.filter((item) => item.layout === null).length;
    const contents = await fetchParts(this.client, new Map(needBody.map((item) => [item.message.uid, textRequests(item.layout, LIMITS.bodySearchFetchBytes, LIMITS.bodySearchFetchBytes)])));
    return selected.filter((item) => {
      if (!needBody.includes(item)) return true;
      const parts = contents.get(item.message.uid) ?? new Map<string, Buffer>();
      const sections = (item.layout?.sections ?? []).slice(0, 3).map((section) => renderSection(section, parts, { partial: true }));
      const matched = matchesTerms(filter.terms, `${headerHaystack(item.headers)} ${foldForMatch(sections.map((section) => section.text).join('\n'))}`);
      // 正文没取全时，不能肯定里面没有这个词
      if (!matched && sections.some((section) => section.lost)) budget.unreadable++;
      return matched;
    });
  }
}

function matchesHeaders(item: Found, criteria: SearchCriteria, filter: Filter): boolean {
  const flags = item.message.flags ?? new Set<string>();
  if (flags.has('\\Deleted')) return false;
  if (criteria.unread !== null && flags.has('\\Seen') === criteria.unread) return false;
  if (criteria.starred !== null && flags.has('\\Flagged') !== criteria.starred) return false;
  if (Number.isFinite(filter.after) || Number.isFinite(filter.before)) {
    if (!item.date || time(item) < filter.after || time(item) >= filter.before) return false;
  }
  if (filter.subject.length > 0 && !matchesTerms(filter.subject, foldForMatch(headerText(item.headers, 'subject')))) return false;
  if (filter.from.length > 0 && !matchesTerms(filter.from, addressHaystack(item.headers, ['from']))) return false;
  if (filter.to.length > 0 && !matchesTerms(filter.to, addressHaystack(item.headers, ['to', 'cc']))) return false;
  return true;
}

const matchesTerms = (terms: string[], haystack: string): boolean => terms.every((term) => haystack.includes(term));

function addressHaystack(headers: Headers, keys: string[]): string {
  return foldForMatch(keys.flatMap((key) => headerAddresses(headers, key)).map(({ name, address }) => `${name} ${address}`).join(' '));
}

function headerHaystack(headers: Headers): string {
  return `${foldForMatch(headerText(headers, 'subject'))} ${addressHaystack(headers, ['from', 'to', 'cc'])}`;
}

/** 空格分开的词都要出现；引号里的当成一个整体。 */
export function parseTerms(query: string): string[] {
  const terms: string[] = [];
  for (const match of query.matchAll(/["“”]([^"“”]+)["“”]|([^\s"“”]+)/g)) {
    const term = foldForMatch(match[1] ?? match[2] ?? '');
    if (term) terms.push(term);
  }
  return terms.slice(0, 12);
}

/** 关键词里写了 Gmail 式的条件（from:张三 is:unread）时，拆成对应的条件。 */
export function expandOperators(criteria: SearchCriteria): SearchCriteria {
  const result = { ...criteria };
  result.query = criteria.query
    .replace(/(^|\s)(from|to|subject|after|since|before|until|in|folder|is|has)[:：](?:["“]([^"”]+)["”]|([^\s"“”]+))/gi, (whole, lead: string, rawKey: string, quoted?: string, plain?: string) => {
      const key = rawKey.toLowerCase();
      const value = (quoted ?? plain ?? '').trim();
      const lower = value.toLowerCase();
      if (key === 'from' || key === 'to' || key === 'subject') result[key] = `${result[key]} ${quoted ? `"${value}"` : value}`.trim();
      else if (key === 'after' || key === 'since') result.after ||= value;
      else if (key === 'before' || key === 'until') result.before ||= value;
      else if (key === 'in' || key === 'folder') result.folder ||= value;
      else if (key === 'is' && lower === 'unread') result.unread ??= true;
      else if (key === 'is' && lower === 'read') result.unread ??= false;
      else if (key === 'is' && (lower === 'starred' || lower === 'flagged')) result.starred ??= true;
      else if (key === 'has' && lower.startsWith('attachment')) result.hasAttachment ??= true;
      else return whole;
      return lead;
    })
    .trim();
  return result;
}

function buildFilter(criteria: SearchCriteria, timeZone: string): Filter {
  const after = criteria.after ? parseDate(criteria.after, timeZone, '开始日期').getTime() : Number.NEGATIVE_INFINITY;
  const before = criteria.before ? parseDate(criteria.before, timeZone, '结束日期').getTime() : Number.POSITIVE_INFINITY;
  if (after >= before) throw new MailError('invalid_input', '开始日期要早于结束日期。结束日期当天不包含在内。');
  return {
    terms: parseTerms(criteria.query),
    from: parseTerms(criteria.from),
    to: parseTerms(criteria.to),
    subject: parseTerms(criteria.subject),
    after,
    before,
  };
}

async function loadLayouts(client: ImapFlow, items: Found[]): Promise<void> {
  const missing = items.filter((item) => item.layout === null);
  if (missing.length === 0) return;
  const structures = await client.fetchAll(missing.map((item) => item.message.uid).join(','), { uid: true, bodyStructure: true }, { uid: true });
  const byUid = new Map(structures.filter((message) => message.bodyStructure).map((message) => [message.uid, message.bodyStructure]));
  for (const item of missing) {
    const layout = describeLayout(byUid.get(item.message.uid));
    item.layout = isEmptyLayout(layout) ? null : layout;
  }
}

/** 预览和正文搜索只看前几段；网页版开头常有大段样式，所以多取一些。 */
function textRequests(layout: MessageLayout | null, htmlBytes: number, plainBytes: number, sections = 3): PartRequest[] {
  const requests: PartRequest[] = [];
  for (const section of (layout?.sections ?? []).slice(0, sections)) {
    if (section.html) requests.push({ key: section.html.part, maxLength: htmlBytes });
    if (section.plain) requests.push({ key: section.plain.part, maxLength: plainBytes });
  }
  return requests;
}

/** 给选中的结果补上附件名和正文预览。 */
async function describe(client: ImapFlow, picked: { scan: FolderScan; found: Found }[]): Promise<SearchHit[]> {
  const snippets = new Map<Found, string>();
  for (const scan of new Set(picked.map((item) => item.scan))) {
    const items = picked.filter((item) => item.scan === scan).map((item) => item.found);
    if (!client.mailbox || client.mailbox.path !== scan.folder.path) await openFolder(client, scan.folder.path, { readOnly: true });
    await loadLayouts(client, items);
    const requests = new Map(items.map((item) => [item.message.uid, textRequests(item.layout, LIMITS.snippetFetchBytes * 5, LIMITS.snippetFetchBytes, 1)]));
    const contents = await fetchParts(client, requests);
    for (const item of items) {
      const section = item.layout?.sections[0];
      const parts = contents.get(item.message.uid);
      if (section && parts) snippets.set(item, truncate(oneLine(splitHistory(renderSection(section, parts, { partial: true }).text).own), LIMITS.snippetChars));
    }
  }
  return picked.map(({ scan, found }) => {
    const flags = found.message.flags ?? new Set<string>();
    return {
      id: encodeId({ folder: scan.folder.path, uidValidity: scan.validity, uid: found.message.uid }, ownerOf(client)),
      folder: scan.folder,
      date: found.date,
      subject: oneLine(headerText(found.headers, 'subject')),
      from: headerAddresses(found.headers, 'from'),
      to: headerAddresses(found.headers, 'to'),
      cc: headerAddresses(found.headers, 'cc'),
      unread: !flags.has('\\Seen'),
      starred: flags.has('\\Flagged'),
      answered: flags.has('\\Answered'),
      attachments: found.layout ? found.layout.attachments.map((part) => part.filename) : null,
      snippet: snippets.get(found) ?? '',
    };
  });
}

/** 把序号列表压缩成 1:5,8,10:12 这样的写法。输入是降序。 */
export function toRange(seqs: number[]): string {
  const ranges: string[] = [];
  for (let i = 0; i < seqs.length; ) {
    let j = i;
    while (j + 1 < seqs.length && seqs[j + 1] === seqs[j]! - 1) j++;
    ranges.push(i === j ? `${seqs[i]}` : `${seqs[j]}:${seqs[i]}`);
    i = j + 1;
  }
  return ranges.reverse().join(',');
}

/** 找到 uid 小于 bound 的最后一封。期间没有删过邮件的话，第一次就能确认。 */
async function seqBelowUid(client: ImapFlow, high: number, bound: number): Promise<number> {
  let low = 0;
  let top = high;
  while (low < top) {
    const step = Math.max(1, Math.ceil((top - low) / 40));
    const points = new Set<number>([top]);
    for (let seq = top; seq > low; seq -= step) points.add(seq);
    const rows = await client.fetchAll([...points].sort((a, b) => a - b).join(','), { uid: true });
    const before = `${low}:${top}`;
    for (const row of rows) {
      if (!points.has(row.seq)) continue;
      if (row.uid < bound) low = Math.max(low, row.seq);
      else top = Math.min(top, row.seq - 1);
    }
    if (`${low}:${top}` === before || step === 1) break;
  }
  return low;
}

/** 继续往下翻用的凭据：原来的搜索条件，每个文件夹翻到哪里了，以及是哪个邮箱的。 */
function encodeCursor(criteria: SearchCriteria, scans: FolderScan[], owner: Owner): string {
  const compact = Object.fromEntries(Object.entries(criteria).filter(([key, value]) => value !== EMPTY_CRITERIA[key as keyof SearchCriteria]));
  const positions = scans.map((scan) => {
    const position = scan.position();
    return position ? [scan.folder.path, position.uidValidity, position.uid, position.seq] : [scan.folder.path];
  });
  return Buffer.from(JSON.stringify([1, compact, positions, markOf(owner)])).toString('base64url');
}

function decodeCursor(cursor: string, owner: Owner): { criteria: SearchCriteria; positions: Map<string, Position | null> } {
  const invalid = (): MailError => new MailError('invalid_input', 'cursor 不对。请原样使用上次搜索返回的 cursor，或者重新搜索。');
  let data: unknown;
  try {
    data = JSON.parse(Buffer.from(cursor.trim(), 'base64url').toString('utf8'));
  } catch {
    throw invalid();
  }
  if (!Array.isArray(data) || data[0] !== 1 || typeof data[1] !== 'object' || data[1] === null || !Array.isArray(data[2]) || data[2].length === 0 || data[2].length > 500) throw invalid();
  if (!belongsTo(data[3], owner)) throw new MailError('invalid_input', `这是另一个邮箱的 cursor，不能用在 ${labelOf(owner)}里。请在这个邮箱里重新搜索。`);

  const criteria: SearchCriteria = { ...EMPTY_CRITERIA };
  for (const [key, value] of Object.entries(data[1] as Record<string, unknown>)) {
    if (!Object.hasOwn(EMPTY_CRITERIA, key)) throw invalid();
    const known = key as keyof SearchCriteria;
    const expected = EMPTY_CRITERIA[known];
    const ok = expected === null ? value === null || typeof value === 'boolean' : typeof value === typeof expected;
    if (!ok) throw invalid();
    Object.assign(criteria, { [known]: value });
  }
  const positions = new Map<string, Position | null>();
  for (const entry of data[2] as unknown[]) {
    if (!Array.isArray(entry) || typeof entry[0] !== 'string' || !entry[0]) throw invalid();
    if (entry.length === 1) {
      positions.set(entry[0], null);
      continue;
    }
    const [path, uidValidity, uid, seq] = entry as [string, unknown, unknown, unknown];
    if (typeof uidValidity !== 'string' || !/^\d{1,20}$/.test(uidValidity) || !Number.isInteger(uid) || !Number.isInteger(seq)) throw invalid();
    positions.set(path, { uidValidity, uid: uid as number, seq: seq as number });
  }
  return { criteria, positions };
}
