import type { ImapFlow } from 'imapflow';
import { LIMITS } from '../constants.ts';
import { MailError } from '../errors.ts';
import {
  buildRaw,
  dedupeRecipients,
  forwardSubject,
  isChineseContext,
  newMessageId,
  type OutgoingAttachment,
  type OutgoingMessage,
  replyRecipients,
  replyReferences,
  replySubject,
  withOriginal,
} from '../mime/compose.ts';
import { hasAnswerPrefix, headerText, parseHeaders, parseMessageIds } from '../mime/headers.ts';
import { embedHtml, expandLinks, textToHtml } from '../mime/html.ts';
import { draftRecipients, parseRecipients } from '../mime/recipients.ts';
import { draftHistory } from '../mime/text.ts';
import type { Provider } from '../providers.ts';
import { type MailAccount, openFolder, ownerOf, providerOf, toMailError } from './client.ts';
import { type Folder, folderByRole, resolveFolder } from './folders.ts';
import { decodeId, encodeId, groupByFolder, type MessageRef, openMessageFolder, validityOf } from './ids.ts';
import { downloadParts, loadMessage, toOriginal } from './read.ts';

export interface ComposeRequest {
  to?: string[] | undefined;
  cc?: string[] | undefined;
  bcc?: string[] | undefined;
  subject?: string | undefined;
  body: string;
  /** 回复哪封信。 */
  replyTo?: string | undefined;
  replyAll?: boolean | undefined;
  /** 转发哪封信。 */
  forward?: string | undefined;
}

export interface PreparedMessage {
  message: OutgoingMessage;
  /** 被回复的那封，发出后标上「已回复」。 */
  original: MessageRef | null;
}

const incomplete = (result: string): MailError => new MailError('mail_error', `原邮件的内容没有下载成功，所以${result}。请再试一次。`);

/** 把要写的内容整理成一封完整的邮件：补全收件人、主题、引用原文和附件。 */
export async function prepareMessage(client: ImapFlow, account: MailAccount, request: ComposeRequest): Promise<PreparedMessage> {
  if (request.replyTo && request.forward) throw new MailError('invalid_input', '回复和转发只能选一个。');
  const given = {
    to: parseRecipients(request.to, '收件人'),
    cc: parseRecipients(request.cc, '抄送'),
    bcc: parseRecipients(request.bcc, '密送'),
  };
  const own = request.body.replace(/\r\n?/g, '\n').trimEnd();
  const common = {
    from: { name: account.displayName, address: account.address },
    messageId: newMessageId(account.address),
    date: new Date(),
  };

  if (request.replyTo) {
    const loaded = await loadMessage(client, request.replyTo);
    if (loaded.missing) throw incomplete('没有写回复');
    const original = toOriginal(loaded);
    const chinese = isChineseContext(own, original.subject, original.text.slice(0, 500));
    const suggested = replyRecipients(original, account.address, request.replyAll ?? false);
    const recipients = dedupeRecipients({
      to: given.to.length > 0 ? given.to : suggested.to,
      cc: [...suggested.cc, ...given.cc],
      bcc: given.bcc,
    });
    return {
      message: { ...common, ...recipients, subject: request.subject?.trim() || replySubject(original.subject, chinese), ...withOriginal(own, original, { chinese, timeZone: account.timeZone, keepHtml: false }), ...replyReferences(original) },
      original: loaded.ref,
    };
  }

  const recipients = dedupeRecipients(given);
  if (request.forward) {
    const loaded = await loadMessage(client, request.forward, { keepHtml: true, maxBodyBytes: LIMITS.wholeBodyBytes });
    if (loaded.cut) throw new MailError('too_large', '这封邮件的正文太长，没法在这里完整转发。请到网页版或手机 App 转发。');
    if (loaded.missing) throw incomplete('没有转发');
    const original = toOriginal(loaded);
    const chinese = isChineseContext(own, original.subject, original.text.slice(0, 500));
    if (loaded.attachments.some((item) => item.id.startsWith('raw-'))) throw new MailError('unsupported', '这封邮件的格式不标准，没法连附件一起转发。请到网页版或手机 App 转发。');
    const { attachments, inlineImages } = loaded.layout;
    // 正文里用到的图片才需要一起带上
    const images = inlineImages.filter((part) => part.contentId && loaded.html.includes(part.contentId));
    const contents = await downloadParts(client, loaded.ref.uid, [...attachments, ...images], LIMITS.forwardMaxBytes);
    const files: OutgoingAttachment[] = contents.map((item, index) => {
      const image = images[index - attachments.length];
      return { filename: item.filename, contentType: item.type, content: item.content, ...(image?.contentId ? { contentId: image.contentId } : {}) };
    });
    return {
      message: { ...common, ...recipients, subject: request.subject?.trim() || forwardSubject(original.subject, chinese), ...withOriginal(own, original, { chinese, timeZone: account.timeZone, keepHtml: true }), attachments: files },
      original: null,
    };
  }

  return { message: { ...common, ...recipients, subject: request.subject?.trim() ?? '', text: own, html: textToHtml(own) }, original: null };
}

export interface DraftResult {
  id: string | null;
  message: OutgoingMessage;
}

/** 在草稿箱里新建草稿。 */
export async function saveDraft(client: ImapFlow, account: MailAccount, request: ComposeRequest): Promise<DraftResult> {
  const folder = await draftsFolder(client);
  const { message } = await prepareMessage(client, account, request);
  return { id: await storeDraft(client, folder, message), message };
}

export interface DraftChanges {
  to?: string[] | undefined;
  cc?: string[] | undefined;
  bcc?: string[] | undefined;
  subject?: string | undefined;
  body?: string | undefined;
}

export interface DraftUpdate extends DraftResult {
  /** 旧的那版有没有移到「已删除」。 */
  oldRemoved: boolean;
  /** 原来插在正文里的图片，换了正文后没有保留的数量。 */
  droppedImages: number;
  /** 换正文时，下面引用的原邮件有没有留着；没换正文时为 null。 */
  keptHistory: boolean | null;
  /** 换正文时，旧草稿里还有一段像是引用的内容没有留下。 */
  droppedQuote: boolean;
  /** 原来的收件人里看不出地址是哪个的，没法保留。 */
  unclear: string[];
}

/**
 * 修改草稿。没写的部分保持原样，附件和引用的原文也留着。
 * IMAP 不能就地修改，所以是先存新的一版，再把旧的移到「已删除」（万一改错了还能找回）。
 */
export async function updateDraft(client: ImapFlow, account: MailAccount, id: string, changes: DraftChanges): Promise<DraftUpdate> {
  if (Object.values(changes).every((value) => value === undefined)) throw new MailError('invalid_input', '请写明要改什么：to、cc、bcc、subject 或 body。');
  const folder = await draftsFolder(client);
  const ref = decodeId(id, ownerOf(client));
  await requireDraft(client, ref, folder);
  const old = await loadMessage(client, id, { keepHtml: true, maxBodyBytes: LIMITS.wholeBodyBytes });
  if (old.missing) throw new MailError('mail_error', '这封草稿的内容没有下载成功，所以没有修改。请再试一次。');
  if (old.cut || old.attachments.some((item) => item.id.startsWith('raw-'))) throw new MailError('unsupported', '这封草稿太大或格式特殊，没法在这里修改。请到网页版或手机 App 修改。');

  const { history, unsure } = changes.body === undefined ? { history: '', unsure: false } : draftHistory(old.text, old.inReplyTo.length + old.references.length > 0 || hasAnswerPrefix(old.subject));
  const content =
    changes.body === undefined
      ? { text: expandLinks(old.text, old.links), html: old.html.trim() ? embedHtml(old.html) : textToHtml(old.text) }
      : replaceOwnText(changes.body, expandLinks(history, old.links), old.html);
  const { attachments, inlineImages } = old.layout;
  const images = inlineImages.filter((part) => part.contentId && content.html.includes(part.contentId));
  const files = await downloadParts(client, ref.uid, [...attachments, ...images], LIMITS.forwardMaxBytes);
  const people = ([['to', '收件人'], ['cc', '抄送'], ['bcc', '密送']] as const).map(([key, label]) => {
    const value = changes[key];
    return value ? { list: parseRecipients(value, label), unclear: [] } : draftRecipients(old.headers.get(key) ?? []);
  });
  const recipients = dedupeRecipients({ to: people[0]!.list, cc: people[1]!.list, bcc: people[2]!.list });
  const message: OutgoingMessage = {
    from: old.from[0]?.address ? old.from[0] : { name: account.displayName, address: account.address },
    ...recipients,
    subject: changes.subject?.trim() ?? old.subject,
    ...content,
    messageId: newMessageId(account.address),
    date: new Date(),
    ...(old.inReplyTo[0] ? { inReplyTo: old.inReplyTo[0] } : {}),
    ...(old.references.length > 0 ? { references: old.references } : {}),
    attachments: files.map((item, index) => {
      const image = images[index - attachments.length];
      return { filename: item.filename, contentType: item.type, content: item.content, ...(image?.contentId ? { contentId: image.contentId } : {}) };
    }),
  };
  const newId = await storeDraft(client, folder, message);
  const oldRemoved = await moveMessages(client, [id], { role: 'trash' }).then((result) => result.changed === 1, () => false);
  return {
    id: newId,
    message,
    oldRemoved,
    droppedImages: inlineImages.length - images.length,
    keptHistory: changes.body === undefined ? null : history !== '',
    droppedQuote: unsure,
    unclear: people.flatMap((item) => item.unclear),
  };
}

/** 换掉自己写的部分，下面引用的原邮件原样留着。 */
function replaceOwnText(body: string, history: string, oldHtml: string): { text: string; html: string } {
  const own = body.replace(/\r\n?/g, '\n').trimEnd();
  if (!history) return { text: own, html: textToHtml(own) };
  // 引用是从「原始邮件」分隔线开始的，就能在网页版里找到同一条线，连排版一起留下；否则只留文字
  const title = /(?<!-)-{2,}(?:&nbsp;|\s)*(?:原始邮件|Original)(?:&nbsp;|\s)*-{2,}/i;
  const html = embedHtml(oldHtml);
  const marker = title.exec(history)?.index === 0 ? title.exec(html) : null;
  const start = marker ? html.lastIndexOf('<', marker.index) : -1;
  return { text: `${own}\n\n\n${history}`, html: `${textToHtml(own)}\n<div><br></div><div><br></div>\n${start === -1 ? textToHtml(history) : html.slice(start)}` };
}

async function draftsFolder(client: ImapFlow): Promise<Folder> {
  const folder = await folderByRole(client, 'drafts');
  if (!folder) throw new MailError('folder_not_found', `没有找到草稿箱。请先在网页版 ${providerOf(client).name}里保存一封草稿，再试一次。`);
  return folder;
}

async function storeDraft(client: ImapFlow, folder: Folder, message: OutgoingMessage): Promise<string | null> {
  const raw = await buildRaw(message, { keepBcc: true });
  const ref = await appendMessage(client, folder, raw, ['\\Draft', '\\Seen'], message.messageId);
  return ref ? encodeId(ref, ownerOf(client)) : null;
}

/** 确认这个编号是草稿箱里的一封草稿，免得把普通邮件当草稿发出或删除。 */
export async function requireDraft(client: ImapFlow, ref: MessageRef, drafts: Folder | undefined): Promise<void> {
  if (drafts && ref.folder === drafts.path) return;
  await openMessageFolder(client, ref, { readOnly: true });
  const message = await client.fetchOne(String(ref.uid), { uid: true, flags: true }, { uid: true });
  if (message && message.flags?.has('\\Draft')) return;
  throw new MailError('invalid_input', '这个编号不是草稿。草稿的 id 由 create_draft 返回，或者用 search_messages 在草稿箱里查。');
}

/** 存进文件夹并返回它的编号；服务器不告诉编号时，按 Message-ID 找回来。 */
export async function appendMessage(client: ImapFlow, folder: Folder, raw: Buffer, flags: string[], messageId: string): Promise<MessageRef | null> {
  const result = await client.append(folder.path, raw, flags, new Date());
  if (!result) throw new MailError('mail_error', `没能存进「${folder.label}」，请再试一次。`);
  if (result.uid && result.uidValidity) return { folder: folder.path, uidValidity: String(result.uidValidity), uid: result.uid };
  return await findByMessageId(client, folder, messageId);
}

export async function findByMessageId(client: ImapFlow, folder: Folder, messageId: string): Promise<MessageRef | null> {
  const mailbox = await openFolder(client, folder.path, { readOnly: true });
  if (mailbox.exists === 0) return null;
  const recent = await client.fetchAll(`${Math.max(1, mailbox.exists - 19)}:${mailbox.exists}`, { uid: true, headers: ['message-id'] });
  const found = recent.reverse().find((item) => parseMessageIds(headerText(parseHeaders(item.headers), 'message-id'))[0] === messageId);
  return found ? { folder: folder.path, uidValidity: validityOf(mailbox), uid: found.uid } : null;
}

/** 彻底删除一封（只用于草稿）。返回有没有真的删掉。 */
export async function removeMessage(client: ImapFlow, ref: MessageRef): Promise<boolean> {
  await openMessageFolder(client, ref, { readOnly: false });
  await guardExpunge(client, [ref.uid]);
  await client.messageDelete(String(ref.uid), { uid: true });
  return (await existing(client, [ref.uid])).length === 0;
}

export interface ChangeResult {
  changed: number;
  /** 已经不存在的邮件数量。 */
  missing: number;
  /** 没处理成的邮件编号，原因在 reasons 里。 */
  failedIds: string[];
  reasons: string[];
}

export async function markMessages(client: ImapFlow, ids: string[], change: { read?: boolean | undefined; starred?: boolean | undefined }): Promise<ChangeResult> {
  if (change.read === undefined && change.starred === undefined) throw new MailError('invalid_input', '请指明要改什么：read（已读/未读）或 starred（星标）。');
  const result: ChangeResult = { changed: 0, missing: 0, failedIds: [], reasons: [] };
  const error = await inGroups(client, ids, result, '标记', async (refs) => {
    await openMessageFolder(client, refs[0]!, { readOnly: false });
    const uids = await existing(client, refs.map((ref) => ref.uid));
    if (uids.length === 0) return { found: 0, stuck: [] };
    const range = uids.join(',');
    for (const [value, flag] of [[change.read, '\\Seen'], [change.starred, '\\Flagged']] as const) {
      if (value === undefined) continue;
      if (value) await client.messageFlagsAdd(range, [flag], { uid: true });
      else await client.messageFlagsRemove(range, [flag], { uid: true });
    }
    // 以服务器上的实际状态为准
    const after = await client.fetchAll(range, { uid: true, flags: true }, { uid: true });
    const applied = new Set(
      after
        .filter(({ flags }) => flags !== undefined && (change.read === undefined || flags.has('\\Seen') === change.read) && (change.starred === undefined || flags.has('\\Flagged') === change.starred))
        .map(({ uid }) => uid),
    );
    const stuck = uids.filter((uid) => !applied.has(uid));
    result.changed += uids.length - stuck.length;
    return { found: uids.length, stuck };
  });
  if (result.changed === 0) throw error ?? gone(result.missing);
  return result;
}

export interface MoveResult extends ChangeResult {
  target: Folder;
  /** 移动后的新编号（服务器提供时才有）。 */
  newIds: string[];
  /** 本来就在目标文件夹里。 */
  already: number;
}

export async function moveMessages(client: ImapFlow, ids: string[], target: string | { role: 'trash' }): Promise<MoveResult> {
  const folder = typeof target === 'string' ? await resolveFolder(client, target) : await folderByRole(client, 'trash');
  if (!folder) throw new MailError('folder_not_found', '没有找到「已删除」文件夹。');
  const result: MoveResult = { target: folder, changed: 0, missing: 0, failedIds: [], reasons: [], already: 0, newIds: [] };
  const error = await inGroups(client, ids, result, '移动', async (refs) => {
    const inTarget = refs[0]!.folder === folder.path;
    await openMessageFolder(client, refs[0]!, { readOnly: inTarget });
    const uids = await existing(client, refs.map((ref) => ref.uid));
    if (inTarget) result.already += uids.length;
    if (inTarget || uids.length === 0) return { found: uids.length, stuck: [] };
    if (!client.capabilities.has('MOVE')) await guardExpunge(client, uids);
    const moved = await client.messageMove(uids.join(','), folder.path, { uid: true });
    const stuck = await existing(client, uids);
    result.changed += uids.length - stuck.length;
    if (moved && moved.uidMap && moved.uidValidity) {
      for (const uid of uids) {
        const next = moved.uidMap.get(uid);
        if (next && !stuck.includes(uid)) result.newIds.push(encodeId({ folder: folder.path, uidValidity: String(moved.uidValidity), uid: next }, ownerOf(client)));
      }
    }
    return { found: uids.length, stuck };
  });
  if (result.changed === 0 && result.already === 0) throw error ?? gone(result.missing);
  return result;
}

/**
 * 按文件夹一组一组地处理，返回遇到的第一个错误。中途出错时接着做后面的，已经做完的照实报告：
 * 不然会以为全都没做，拿着已经失效的编号再来一遍。
 */
async function inGroups(
  client: ImapFlow,
  ids: string[],
  result: ChangeResult,
  name: '标记' | '移动',
  action: (refs: MessageRef[]) => Promise<{ found: number; stuck: number[] }>,
): Promise<MailError | undefined> {
  if (ids.length === 0) throw new MailError('invalid_input', '请给出至少一封邮件的 id。');
  if (ids.length > LIMITS.modifyMaxMessages) throw new MailError('invalid_input', `一次最多处理 ${LIMITS.modifyMaxMessages} 封，请分批进行。`);
  const errors: MailError[] = [];
  const owner = ownerOf(client);
  const { provider } = owner;
  const fail = (refs: MessageRef[], error: MailError): void => {
    errors.push(error);
    result.failedIds.push(...refs.map((ref) => encodeId(ref, owner)));
    if (!result.reasons.includes(error.message)) result.reasons.push(error.message);
  };
  const groups = groupByFolder(ids, owner);
  for (const [index, refs] of groups.entries()) {
    try {
      const { found, stuck } = await action(refs);
      result.missing += refs.length - found;
      if (stuck.length > 0) fail(refs.filter((ref) => stuck.includes(ref.uid)), notApplied(name, provider));
    } catch (error) {
      if (client.usable) {
        fail(refs, toMailError(error, { provider }));
        continue;
      }
      // 连接断了，后面的也没法做
      fail(groups.slice(index).flat(), toMailError(error, { provider }));
      break;
    }
  }
  return errors[0];
}

async function existing(client: ImapFlow, uids: number[]): Promise<number[]> {
  const wanted = new Set(uids);
  const found = await client.fetchAll(uids.join(','), { uid: true, flags: true }, { uid: true });
  return [...new Set(found.map((item) => item.uid).filter((uid) => wanted.has(uid)))];
}

/**
 * 有的服务器只能「清空所有带删除标记的邮件」，不能只删指定的几封。
 * 遇到这种情况，先确认没有别的软件标记过要删的邮件，避免误删。
 */
async function guardExpunge(client: ImapFlow, uids: number[]): Promise<void> {
  if (client.capabilities.has('UIDPLUS')) return;
  const marked = await client.search({ deleted: true }, { uid: true });
  if (!Array.isArray(marked) || marked.some((uid) => !uids.includes(uid))) {
    throw new MailError('unsupported', `这个文件夹里有别的软件标记删除、还没清理的邮件。为避免误删，没有执行。请先到网页版 ${providerOf(client).name}处理。`);
  }
}

function gone(count: number): MailError {
  return new MailError('not_found', count > 1 ? `这 ${count} 封邮件都找不到了，可能已经被移动或删除。请重新搜索。` : '找不到这封邮件，可能已经被移动或删除。请重新搜索。');
}

function notApplied(action: '标记' | '移动', provider: Provider): MailError {
  return new MailError('rejected', `${provider.name}没有执行${action}。${provider.changeRefused}`);
}
