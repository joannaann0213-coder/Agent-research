import type { FetchMessageObject, FetchQueryObject, ImapFlow } from 'imapflow';
import PostalMime from 'postal-mime';
import { LIMITS } from '../constants.ts';
import { MailError } from '../errors.ts';
import { decodeTransfer } from '../mime/charset.ts';
import type { OriginalMessage } from '../mime/compose.ts';
import { type Headers, headerAddresses, headerText, type MailAddress, parseHeaders, parseMessageIds } from '../mime/headers.ts';
import { expandLinks, type HtmlLink, htmlToText, textToHtml } from '../mime/html.ts';
import { decodedSize, describeLayout, isEmptyLayout, type MessageLayout, type PartInfo } from '../mime/structure.ts';
import { oneLine, safeCut, stripInvisible, tidyText } from '../mime/text.ts';
import { decodeText, fetchParts, messageDate, type PartRequest, renderSection, requireHeaders } from './body.ts';
import { providerOf } from './client.ts';
import { type Folder, folderByPath } from './folders.ts';
import { decodeId, encodeId, type MessageRef, messageGone, openMessageFolder } from './ids.ts';

export interface AttachmentInfo {
  /** 传给 get_attachment 的编号。 */
  id: string;
  filename: string;
  type: string;
  size: number;
}

/** 一封读出来的邮件。正文已经变成文字，但还没分页。 */
export interface LoadedMessage {
  id: string;
  ref: MessageRef;
  folder: Folder;
  seq: number;
  headers: Headers;
  date: Date | null;
  subject: string;
  from: MailAddress[];
  to: MailAddress[];
  cc: MailAddress[];
  bcc: MailAddress[];
  replyTo: MailAddress[];
  messageId: string;
  inReplyTo: string[];
  references: string[];
  unread: boolean;
  starred: boolean;
  answered: boolean;
  draft: boolean;
  text: string;
  links: HtmlLink[];
  hiddenOnly: boolean;
  /** 正文太大，只取了前面一部分。 */
  cut: boolean;
  /** 服务器没有给出正文，或者只给了一部分。和「正文是空的」不是一回事。 */
  missing: boolean;
  html: string;
  attachments: AttachmentInfo[];
  inlineImages: AttachmentInfo[];
  layout: MessageLayout;
}

const HEADER_FIELDS = ['subject', 'from', 'to', 'cc', 'bcc', 'reply-to', 'date', 'message-id', 'in-reply-to', 'references'];
const RAW_LIMIT = 25_000_000;
/** 从整封原文里解析出来的附件，编号用这个前缀。 */
const RAW_PREFIX = 'raw-';

export async function loadMessage(client: ImapFlow, id: string, options: { keepHtml?: boolean; maxBodyBytes?: number } = {}): Promise<LoadedMessage> {
  const ref = decodeId(id, providerOf(client));
  await openMessageFolder(client, ref, { readOnly: true });
  const message = await fetchWithStructure(client, ref.uid, { flags: true, internalDate: true, headers: HEADER_FIELDS });
  requireHeaders(message);
  const folder = await folderByPath(client, ref.folder);
  return await loadBody(client, { ref, folder, message }, options);
}

/**
 * 连同结构信息一起取一封信。163 偶尔会给出不合规范的结构，邮件库读不懂就把整条回答丢掉，看起来像是没有这封信。
 * 所以没取到时，不要结构再取一次：取到了就按「没有结构信息」处理，还是没有才算真的不在了。
 */
async function fetchWithStructure(client: ImapFlow, uid: number, query: FetchQueryObject): Promise<FetchMessageObject> {
  for (const bodyStructure of [true, false]) {
    const message = await client.fetchOne(String(uid), { ...query, uid: true, bodyStructure }, { uid: true });
    if (message && message.uid === uid) return message;
  }
  throw messageGone();
}

/** 文件夹已经打开、信头和结构已经取到时，继续取正文。 */
export async function loadBody(
  client: ImapFlow,
  source: { ref: MessageRef; folder: Folder; message: FetchMessageObject },
  options: { keepHtml?: boolean; maxBodyBytes?: number } = {},
): Promise<LoadedMessage> {
  const { ref, folder, message } = source;
  const limit = options.maxBodyBytes ?? LIMITS.bodyFetchBytes;
  const headers = parseHeaders(message.headers);
  const layout = describeLayout(message.bodyStructure);
  await fixFilenames(client, ref.uid, layout);

  const sections = layout.sections.slice(0, 20);
  const contents = new Map<string, Buffer>();
  const load = async (parts: PartInfo[]): Promise<void> => {
    const requests: PartRequest[] = parts.map((part) => ({ key: part.part, maxLength: limit }));
    const fetched = await fetchParts(client, new Map([[ref.uid, requests]]));
    for (const [key, value] of fetched.get(ref.uid) ?? []) contents.set(key, value);
  };
  await load(sections.map((section) => section.html ?? section.plain!));
  // 网页版没有可见文字时，再看纯文字版
  const retry = sections.filter((section) => section.html && section.plain && !visible(renderSection({ html: section.html }, contents, { partial: true })));
  if (retry.length > 0) await load(retry.map((section) => section.plain!));

  const isCut = (part: PartInfo | undefined): boolean => part !== undefined && (contents.get(part.part)?.length ?? 0) >= limit;
  const cut = layout.sections.length > sections.length || sections.some((section) => isCut(section.html ?? section.plain));
  const rendered = sections.map((section) => renderSection(section, contents, { partial: isCut(section.html ?? section.plain) }));
  const merged = mergeSections(rendered);

  const flags = message.flags ?? new Set<string>();
  const loaded: LoadedMessage = {
    id: encodeId(ref, providerOf(client)),
    ref,
    folder,
    seq: message.seq,
    headers,
    date: messageDate(message, headers.get('date')?.[0]),
    ...describeHeaders(headers),
    unread: !flags.has('\\Seen'),
    starred: flags.has('\\Flagged'),
    answered: flags.has('\\Answered'),
    draft: flags.has('\\Draft') || folder.role === 'drafts',
    ...merged,
    cut,
    missing: false,
    html: options.keepHtml && sections.some((section) => section.html) ? sections.map((section, index) => (section.html ? decodeText(section.html, contents.get(section.html.part), true) : `<div>${textToHtml(rendered[index]!.text)}</div>`)).join('\n') : '',
    attachments: layout.attachments.map(toAttachmentInfo),
    inlineImages: layout.inlineImages.map(toAttachmentInfo),
    layout,
  };

  if (isEmptyLayout(layout) || rendered.some((section) => section.lost)) return await loadFromSource(client, loaded, options);
  return loaded;
}

const visible = (rendered: { text: string; hiddenOnly: boolean }): boolean => rendered.text !== '' && !rendered.hiddenOnly;

export function describeHeaders(headers: Headers): Pick<LoadedMessage, 'subject' | 'from' | 'to' | 'cc' | 'bcc' | 'replyTo' | 'messageId' | 'inReplyTo' | 'references'> {
  return {
    subject: oneLine(headerText(headers, 'subject')),
    from: headerAddresses(headers, 'from'),
    to: headerAddresses(headers, 'to'),
    cc: headerAddresses(headers, 'cc'),
    bcc: headerAddresses(headers, 'bcc'),
    replyTo: headerAddresses(headers, 'reply-to'),
    messageId: parseMessageIds(headers.get('message-id')?.[0])[0] ?? '',
    inReplyTo: parseMessageIds(headers.get('in-reply-to')?.[0]),
    references: parseMessageIds(headers.get('references')?.[0]),
  };
}

/** 多段正文接在一起，链接重新编号。 */
function mergeSections(sections: { text: string; links: HtmlLink[]; hiddenOnly: boolean }[]): { text: string; links: HtmlLink[]; hiddenOnly: boolean } {
  const links: HtmlLink[] = [];
  const texts: string[] = [];
  for (const section of sections) {
    if (!section.text) continue;
    const offset = links.length;
    texts.push(offset === 0 ? section.text : section.text.replace(/\[链接(\d+)\]/g, (whole, n: string) => (Number(n) <= section.links.length ? `[链接${Number(n) + offset}]` : whole)));
    links.push(...section.links);
  }
  const shown = sections.filter((section) => section.text);
  return { text: texts.join('\n\n'), links, hiddenOnly: shown.length > 0 && shown.every((section) => section.hiddenOnly) };
}

function toAttachmentInfo(part: PartInfo): AttachmentInfo {
  return { id: part.part, filename: part.filename, type: part.type, size: decodedSize(part) };
}

/** 附件名直接写了 GBK 字节时，服务器的结构信息里会是乱码；从原始信头重新解码。 */
async function fixFilenames(client: ImapFlow, uid: number, layout: MessageLayout): Promise<void> {
  const broken = [...layout.attachments, ...layout.inlineImages].filter((part) => part.filename.includes('\ufffd')).slice(0, 20);
  if (broken.length === 0) return;
  const fetched = await fetchParts(client, new Map([[uid, broken.map((part) => ({ key: `${part.part}.MIME`, maxLength: 8_000 }))]]));
  for (const part of broken) {
    const headers = parseHeaders(fetched.get(uid)?.get(`${part.part}.MIME`));
    const name = /(?:file)?name\s*=\s*(?:"([^"]+)"|([^;\s]+))/i.exec(headerText(headers, 'content-disposition') || headerText(headers, 'content-type'));
    const value = oneLine(name?.[1] ?? name?.[2] ?? '');
    if (value && !value.includes('\ufffd')) part.filename = value;
  }
}

/** 结构信息不可用，或者正文没取全时，下载整封原文自己解析。 */
async function loadFromSource(client: ImapFlow, loaded: LoadedMessage, options: { keepHtml?: boolean }): Promise<LoadedMessage> {
  const parsed = await parseSource(client, loaded.ref.uid).catch((error: unknown) => {
    // 连接断了就换一个连接重来，不能当成这封信有问题
    if (!client.usable) throw error;
    return null;
  });
  if (!parsed) return { ...loaded, missing: true };
  const html = parsed.html ? htmlToText(parsed.html) : null;
  const plain = tidyText(stripInvisible(parsed.text ?? ''));
  const useHtml = html !== null && html.text !== '' && (!html.hiddenOnly || !plain);
  return {
    ...loaded,
    text: useHtml ? html.text : plain,
    links: useHtml ? html.links : [],
    hiddenOnly: useHtml && html.hiddenOnly,
    cut: parsed.cut,
    html: options.keepHtml ? (parsed.html ?? '') : '',
    // 结构信息可用时，附件还是按原来的编号单独下载
    ...(isEmptyLayout(loaded.layout) ? { attachments: sourceAttachments(parsed), inlineImages: [] } : {}),
  };
}

/** cut：邮件太大，只下载了前面一部分。 */
type ParsedSource = Awaited<ReturnType<typeof PostalMime.parse>> & { cut: boolean };

function sourceAttachments(parsed: ParsedSource): AttachmentInfo[] {
  return parsed.attachments.map((item, index) => ({
    id: `${RAW_PREFIX}${index + 1}`,
    filename: oneLine(item.filename ?? '') || '未命名附件',
    type: item.mimeType,
    size: (item.content as ArrayBuffer).byteLength,
  }));
}

async function parseSource(client: ImapFlow, uid: number): Promise<ParsedSource> {
  const message = await client.fetchOne(String(uid), { uid: true, source: { maxLength: RAW_LIMIT } }, { uid: true });
  if (!message) throw messageGone();
  const { source } = message;
  if (!source?.length) throw new MailError('mail_error', '这封邮件的内容没有下载成功，请再试一次。');
  return { ...(await PostalMime.parse(source, { maxNestingDepth: 50, maxRfc822NestingDepth: 3 })), cut: source.length >= RAW_LIMIT };
}

export interface AttachmentContent extends AttachmentInfo {
  content: Buffer;
  /** 文字附件声明的编码。 */
  charset?: string;
}

/** 下载一个附件。wanted 可以是编号、文件名；只有一个附件时可以不写。 */
export async function loadAttachment(client: ImapFlow, id: string, wanted: string | undefined, maxBytes: number = LIMITS.attachmentMaxBytes): Promise<AttachmentContent> {
  const ref = decodeId(id, providerOf(client));
  await openMessageFolder(client, ref, { readOnly: true });
  const key = wanted?.trim() ?? '';
  if (key.startsWith(RAW_PREFIX)) return sourceAttachment(await parseSource(client, ref.uid), key, maxBytes);

  const pick = (attachments: AttachmentInfo[], images: AttachmentInfo[]): string => pickAttachment(attachments, images, key, providerOf(client).name).id;
  const layout = describeLayout((await fetchWithStructure(client, ref.uid, {})).bodyStructure);
  if (isEmptyLayout(layout)) {
    const parsed = await parseSource(client, ref.uid);
    return sourceAttachment(parsed, pick(sourceAttachments(parsed), []), maxBytes);
  }
  await fixFilenames(client, ref.uid, layout);
  const wantedId = pick(layout.attachments.map(toAttachmentInfo), layout.inlineImages.map(toAttachmentInfo));
  const [content] = await downloadParts(client, ref.uid, [...layout.attachments, ...layout.inlineImages].filter((part) => part.part === wantedId).slice(0, 1), maxBytes);
  return content!;
}

function pickAttachment(attachments: AttachmentInfo[], images: AttachmentInfo[], key: string, mailbox: string): AttachmentInfo {
  const all = [...attachments, ...images];
  if (all.length === 0) throw new MailError('not_found', `这封邮件没有附件。${mailbox}的「超大附件」不在邮件里，而是正文中的下载链接。`);
  if (!key) {
    if (attachments.length === 1) return attachments[0]!;
    if (all.length === 1) return all[0]!;
  }
  const byName = all.filter((item) => item.filename.toLowerCase() === key.toLowerCase());
  const found = all.find((item) => item.id === key) ?? (byName.length === 1 ? byName[0] : undefined);
  if (found) return found;
  const list = all.slice(0, 30).map((item) => `${item.id}（${item.filename}）`).join('、');
  throw new MailError('not_found', `${key ? `没有编号或文件名是「${oneLine(key).slice(0, 60)}」的附件` : '请指明要哪个附件'}。这封邮件的附件：${list}。`);
}

/** 下载若干附件并去掉传输编码。文件夹要先打开。 */
export async function downloadParts(client: ImapFlow, uid: number, parts: PartInfo[], maxBytes: number): Promise<AttachmentContent[]> {
  if (parts.length === 0) return [];
  const total = parts.reduce((sum, part) => sum + decodedSize(part), 0);
  if (total > maxBytes) {
    throw new MailError('too_large', `附件太大（约 ${(total / 1024 / 1024).toFixed(1)} MB，上限 ${Math.round(maxBytes / 1024 / 1024)} MB）。请到网页版或手机 App 下载。`);
  }
  const maxLength = Math.ceil(maxBytes * 1.4);
  const fetched = await fetchParts(client, new Map([[uid, parts.map((part) => ({ key: part.part, maxLength }))]]));
  const contents = fetched.get(uid);
  return parts.map((part) => {
    const raw = contents?.get(part.part);
    if (!raw && part.size > 0) throw new MailError('mail_error', `附件「${part.filename}」没有下载成功，请再试一次。`);
    // 服务器报的大小不一定准。下载到上限说明内容不全，不能当成完整的附件
    if (raw && raw.length >= maxLength) throw new MailError('too_large', '附件太大，请到网页版或手机 App 下载。');
    const content = raw ? decodeTransfer(raw, part.encoding) : Buffer.alloc(0);
    return { ...toAttachmentInfo(part), size: content.length, content, ...(part.charset ? { charset: part.charset } : {}) };
  });
}

function sourceAttachment(parsed: ParsedSource, key: string, maxBytes: number): AttachmentContent {
  const item = parsed.attachments[Number(key.slice(RAW_PREFIX.length)) - 1];
  if (!item) throw new MailError('not_found', '找不到这个附件，请用 get_message 重新查看附件编号。');
  if (parsed.cut) throw new MailError('too_large', '这封邮件太大，附件没法完整下载。请到网页版或手机 App 下载。');
  const content = Buffer.from(item.content as ArrayBuffer);
  if (content.length > maxBytes) throw new MailError('too_large', '附件太大，请到网页版或手机 App 下载。');
  return { id: key, filename: oneLine(item.filename ?? '') || '未命名附件', type: item.mimeType, size: content.length, content };
}

/** 回复和转发时引用这封信。 */
export function toOriginal(message: LoadedMessage): OriginalMessage {
  return {
    messageId: message.messageId,
    inReplyTo: message.inReplyTo,
    references: message.references,
    subject: message.subject,
    from: message.from,
    replyTo: message.replyTo,
    to: message.to,
    cc: message.cc,
    date: message.date,
    text: expandLinks(message.text, message.links),
    cut: message.cut,
    sent: message.folder.role === 'sent',
    ...(message.html.trim() ? { html: message.html } : {}),
  };
}

/** 按字符分页，尽量在换行处断开。 */
export function pageText(text: string, offset: number, max: number): { text: string; next: number | null } {
  const start = safeCut(text, Math.min(Math.max(0, offset), text.length));
  if (text.length - start <= max) return { text: text.slice(start), next: null };
  let end = safeCut(text, start + max);
  const newline = text.lastIndexOf('\n', end);
  if (newline > start + max * 0.7) end = newline + 1;
  return { text: text.slice(start, end), next: end };
}
