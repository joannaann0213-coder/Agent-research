import type { ImapFlow } from 'imapflow';
import { MailError } from '../errors.ts';
import { buildRaw, newMessageId } from '../mime/compose.ts';
import { headerAddresses, headerText, type MailAddress, parseHeaders, parseMessageIds } from '../mime/headers.ts';
import { oneLine } from '../mime/text.ts';
import { type MailAccount, type MailPool, openFolder } from './client.ts';
import { type Folder, folderByRole } from './folders.ts';
import { decodeId, type MessageRef, messageGone, openMessageFolder } from './ids.ts';
import { deliver } from './smtp.ts';
import { appendMessage, type ComposeRequest, moveMessages, prepareMessage, removeMessage, requireDraft } from './write.ts';

export interface SendResult {
  to: MailAddress[];
  cc: MailAddress[];
  bcc: MailAddress[];
  subject: string;
  /** 服务器不接受、所以没发到的收件人。其他人已经发出。 */
  rejected: string[];
  /** 「已发送」里有没有这封信。 */
  savedToSent: boolean;
  /** 发送草稿后，草稿有没有清掉；不是发草稿时为 null。 */
  draftRemoved: boolean | null;
}

const SEND_WINDOW_MS = 10 * 60_000;
const SEND_MAX = 20;
const recentSends = new Map<string, number[]>();

/** 防止失控的自动化连续发信。QQ 自己也会限制，触发后账号可能暂时不能发信。 */
function checkSendRate(address: string): void {
  const now = Date.now();
  const recent = (recentSends.get(address) ?? []).filter((time) => now - time < SEND_WINDOW_MS);
  if (recent.length >= SEND_MAX) throw new MailError('rejected', `10 分钟内最多发 ${SEND_MAX} 封，先歇一会儿。短时间大量发信可能会被 QQ 限制账号。`);
  if (recentSends.size > 5000) recentSends.clear();
  recentSends.set(address, [...recent, now]);
}

export async function sendNew(pool: MailPool, account: MailAccount, request: ComposeRequest): Promise<SendResult> {
  const { message, original } = await pool.run(account, { readOnly: true }, (client) => prepareMessage(client, account, request));
  if (message.to.length + message.cc.length + message.bcc.length === 0) throw new MailError('invalid_input', '还没有收件人。');
  if (!message.subject) throw new MailError('invalid_input', '还没有主题。请写上主题再发送。');
  const raw = await buildRaw(message, { keepBcc: false });
  checkSendRate(account.address);
  const { rejected } = await deliver(pool, account, raw, [...message.to, ...message.cc, ...message.bcc].map((item) => item.address));

  const { to, cc, bcc, subject } = message;
  // 信已经发出去了，后面的整理工作失败也不能报成「发送失败」
  const savedToSent = await pool
    .run(account, { readOnly: false }, async (client) => {
      if (original) await markAnswered(client, original).catch(() => {});
      return await ensureSentCopy(client, raw, message.messageId, subject);
    })
    .catch(() => false);
  return { to, cc, bcc, subject, rejected, savedToSent, draftRemoved: null };
}

export async function sendDraft(pool: MailPool, account: MailAccount, id: string): Promise<SendResult> {
  const ref = decodeId(id);
  const source = await pool.run(account, { readOnly: true }, async (client) => {
    await requireDraft(client, ref, await folderByRole(client, 'drafts'));
    await openMessageFolder(client, ref, { readOnly: true });
    const message = await client.fetchOne(String(ref.uid), { uid: true, source: true }, { uid: true });
    if (!message || !message.source) throw messageGone();
    return message.source;
  });

  const headers = parseHeaders(source);
  const [to, cc, bcc] = ['to', 'cc', 'bcc'].map((key) => headerAddresses(headers, key).filter((item) => item.address)) as [MailAddress[], MailAddress[], MailAddress[]];
  const subject = oneLine(headerText(headers, 'subject'));
  if (to.length + cc.length + bcc.length === 0) throw new MailError('invalid_input', '这封草稿还没有收件人，请先补上。');
  const invalid = [...to, ...cc, ...bcc].find((item) => !/^[^\s@<>]+@[^\s@<>]+\.[^\s@<>]+$/.test(item.address));
  if (invalid) throw new MailError('invalid_input', `草稿里的收件人「${oneLine(invalid.address).slice(0, 80)}」不是有效的邮箱地址。`);

  const messageId = parseMessageIds(headers.get('message-id')?.[0])[0] ?? newMessageId(account.address);
  const raw = rewriteHeaders(source, { remove: ['bcc', 'date', 'message-id', 'x-unsent'], add: [`Date: ${new Date().toUTCString().replace('GMT', '+0000')}`, `Message-ID: ${messageId}`] });
  checkSendRate(account.address);
  const { rejected } = await deliver(pool, account, raw, [...to, ...cc, ...bcc].map((item) => item.address));

  const after = await pool
    .run(account, { readOnly: false }, async (client) => {
      const savedToSent = await ensureSentCopy(client, raw, messageId, subject).catch(() => false);
      // 「已发送」里没有副本时，草稿是唯一的底稿，移到「已删除」，不彻底删掉
      const clear = savedToSent ? removeMessage(client, ref) : moveMessages(client, [id], { role: 'trash' }).then((moved) => moved.changed > 0);
      return { savedToSent, draftRemoved: await clear.catch(() => false) };
    })
    .catch(() => ({ savedToSent: false, draftRemoved: false }));
  return { to, cc, bcc, subject, rejected, ...after };
}

async function markAnswered(client: ImapFlow, ref: MessageRef): Promise<void> {
  await openMessageFolder(client, ref, { readOnly: false });
  await client.messageFlagsAdd(String(ref.uid), ['\\Answered'], { uid: true });
}

/**
 * 确保「已发送」里有这封信。QQ 邮箱通常会自己存一份，这时再存会被拒绝
 * （Mail has saved by smtp!），那其实是好事。
 */
async function ensureSentCopy(client: ImapFlow, raw: Buffer, messageId: string, subject: string): Promise<boolean> {
  const folder = await folderByRole(client, 'sent');
  if (!folder) return false;
  if (await alreadySent(client, folder, messageId, subject)) return true;
  try {
    await appendMessage(client, folder, raw, ['\\Seen'], messageId);
    return true;
  } catch (error) {
    const text = String((error as { responseText?: string }).responseText ?? (error as Error).message ?? '');
    if (/saved by smtp/i.test(text)) return true;
    throw error;
  }
}

async function alreadySent(client: ImapFlow, folder: Folder, messageId: string, subject: string): Promise<boolean> {
  const mailbox = await openFolder(client, folder.path, { readOnly: true });
  if (mailbox.exists === 0) return false;
  const recent = await client.fetchAll(`${Math.max(1, mailbox.exists - 9)}:${mailbox.exists}`, { uid: true, internalDate: true, headers: ['message-id', 'subject'] });
  return recent.some((item) => {
    const headers = parseHeaders(item.headers);
    if (parseMessageIds(headers.get('message-id')?.[0])[0] === messageId) return true;
    // 服务器可能换掉了 Message-ID：两分钟内、主题一样的也算
    const age = item.internalDate instanceof Date ? Math.abs(Date.now() - item.internalDate.getTime()) : Number.POSITIVE_INFINITY;
    return subject !== '' && age < 120_000 && oneLine(headerText(headers, 'subject')) === subject;
  });
}

/** 改写原始邮件的信头，正文一个字节都不动。 */
export function rewriteHeaders(raw: Buffer, change: { remove: string[]; add: string[] }): Buffer {
  let position = 0;
  let skipping = false;
  const kept: Buffer[] = [];
  while (position < raw.length) {
    const newline = raw.indexOf(0x0a, position);
    const end = newline === -1 ? raw.length : newline + 1;
    const line = raw.subarray(position, end);
    if (line[0] === 0x0a || (line[0] === 0x0d && line[1] === 0x0a)) break;
    const folded = line[0] === 0x20 || line[0] === 0x09;
    if (!folded) {
      const name = line.subarray(0, Math.max(0, line.indexOf(0x3a))).toString('latin1').trim().toLowerCase();
      skipping = change.remove.includes(name);
    }
    if (!skipping) kept.push(line);
    position = end;
  }
  const added = Buffer.from(change.add.map((line) => `${line}\r\n`).join(''));
  return Buffer.concat([...kept, added, raw.subarray(position)]);
}
