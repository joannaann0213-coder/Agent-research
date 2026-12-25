import { setTimeout as sleep } from 'node:timers/promises';
import type { ImapFlow } from 'imapflow';
import { MailError } from '../errors.ts';
import { buildRaw, newMessageId, type OutgoingMessage } from '../mime/compose.ts';
import { headerAddresses, headerText, type MailAddress, parseHeaders, parseMessageIds } from '../mime/headers.ts';
import { draftRecipients, isValidAddress } from '../mime/recipients.ts';
import { oneLine } from '../mime/text.ts';
import { type MailAccount, type MailPool, openFolder, providerOf } from './client.ts';
import { type Folder, folderByRole } from './folders.ts';
import { decodeId, type MessageRef, messageGone, openMessageFolder } from './ids.ts';
import { deliver } from './smtp.ts';
import { appendMessage, type ComposeRequest, findByMessageId, moveMessages, prepareMessage, removeMessage, requireDraft } from './write.ts';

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
const recentSends = new Map<string, { time: number; messageId: string }[]>();

/** 防止失控的自动化连续发信。邮箱自己也会限制，触发后账号可能暂时不能发信。 */
function checkSendRate(address: string, messageId: string): void {
  const now = Date.now();
  const recent = (recentSends.get(address) ?? []).filter(({ time }) => now - time < SEND_WINDOW_MS);
  if (recent.length >= SEND_MAX) throw new MailError('rejected', `10 分钟内最多发 ${SEND_MAX} 封，先歇一会儿。短时间大量发信，账号可能会被限制。`);
  if (recentSends.size > 5000) recentSends.clear();
  recentSends.set(address, [...recent, { time: now, messageId }]);
}

export async function sendNew(pool: MailPool, account: MailAccount, request: ComposeRequest): Promise<SendResult> {
  const { message, original } = await pool.run(account, { readOnly: true }, (client) => prepareMessage(client, account, request));
  if (message.to.length + message.cc.length + message.bcc.length === 0) throw new MailError('invalid_input', '还没有收件人。');
  if (!message.subject) throw new MailError('invalid_input', '还没有主题。请写上主题再发送。');
  const raw = await buildRaw(message, { keepBcc: false });
  checkSendRate(account.address, message.messageId);
  const { rejected } = await deliver(pool, account, raw, [...message.to, ...message.cc, ...message.bcc].map((item) => item.address));

  const { to, cc, bcc, subject } = message;
  // 信已经发出去了，后面的整理工作失败也不能报成「发送失败」
  const copy = await pool
    .run(account, { readOnly: false }, async (client) => {
      if (original) await markAnswered(client, original).catch(() => {});
      return await ensureSentCopy(client, account.address, message, await buildRaw(message, { keepBcc: true }));
    })
    .catch(() => 'missing' as const);
  return { to, cc, bcc, subject, rejected, savedToSent: copy !== 'missing', draftRemoved: null };
}

export async function sendDraft(pool: MailPool, account: MailAccount, id: string): Promise<SendResult> {
  const ref = decodeId(id, { provider: pool.provider, address: account.address });
  const source = await pool.run(account, { readOnly: true }, async (client) => {
    await requireDraft(client, ref, await folderByRole(client, 'drafts'));
    await openMessageFolder(client, ref, { readOnly: true });
    const message = await client.fetchOne(String(ref.uid), { uid: true, source: true }, { uid: true });
    if (!message) throw messageGone();
    if (!message.source?.length) throw new MailError('mail_error', '这封草稿的内容没有下载成功，所以没有发出。请再试一次。');
    return message.source;
  });

  const headers = parseHeaders(source);
  const people = ['to', 'cc', 'bcc'].map((key) => draftRecipients(headers.get(key) ?? []));
  const [to, cc, bcc] = people.map((item) => item.list) as [MailAddress[], MailAddress[], MailAddress[]];
  const unclear = people.flatMap((item) => item.unclear);
  if (unclear.length > 0) throw new MailError('invalid_input', `草稿的收件人「${unclear.slice(0, 5).join('、')}」看不出是哪个邮箱地址，所以没有发出。请先用 update_draft 写明完整地址。`);
  const subject = oneLine(headerText(headers, 'subject'));
  if (to.length + cc.length + bcc.length === 0) throw new MailError('invalid_input', '这封草稿还没有收件人，请先补上。');
  const invalid = [...to, ...cc, ...bcc].find((item) => !isValidAddress(item.address));
  if (invalid) throw new MailError('invalid_input', `草稿里的收件人「${oneLine(invalid.address).slice(0, 80)}」不是有效的邮箱地址。`);

  const messageId = parseMessageIds(headers.get('message-id')?.[0])[0] ?? newMessageId(account.address);
  const full = rewriteHeaders(source, { remove: ['date', 'message-id', 'x-unsent'], add: [`Date: ${new Date().toUTCString().replace('GMT', '+0000')}`, `Message-ID: ${messageId}`] });
  const raw = rewriteHeaders(full, { remove: ['bcc'], add: [] });
  checkSendRate(account.address, messageId);
  const { rejected } = await deliver(pool, account, raw, [...to, ...cc, ...bcc].map((item) => item.address));

  const after = await pool
    .run(account, { readOnly: false }, async (client) => {
      const copy = await ensureSentCopy(client, account.address, { to, cc, subject, messageId }, full).catch(() => 'missing' as const);
      // 确认「已发送」里有这封，才把草稿彻底删掉；不然它可能是唯一的底稿，移到「已删除」
      const clear = copy === 'confirmed' ? removeMessage(client, ref) : moveMessages(client, [id], { role: 'trash' }).then((moved) => moved.changed > 0);
      return { savedToSent: copy !== 'missing', draftRemoved: await clear.catch(() => false) };
    })
    .catch(() => ({ savedToSent: false, draftRemoved: false }));
  return { to, cc, bcc, subject, rejected, ...after };
}

async function markAnswered(client: ImapFlow, ref: MessageRef): Promise<void> {
  await openMessageFolder(client, ref, { readOnly: false });
  await client.messageFlagsAdd(String(ref.uid), ['\\Answered'], { uid: true });
}

/** 「已发送」里有没有这封信：编号对得上才算确认；只是看起来像的，不能当作已经留底。 */
type SentCopy = 'confirmed' | 'likely' | 'missing';
type SentMail = Pick<OutgoingMessage, 'to' | 'cc' | 'subject' | 'messageId'>;

/**
 * 确保「已发送」里有这封信。QQ 邮箱通常会自己存一份，这时再存会被拒绝
 * （Mail has saved by smtp!），那其实是好事。163 也会自己存，但可能晚几秒才出现，而且不会拒绝，
 * 所以要多看几次再决定，免得存成两份。自己存的这份带着密送名单，方便以后查。
 */
async function ensureSentCopy(client: ImapFlow, self: string, mail: SentMail, full: Buffer): Promise<SentCopy> {
  const folder = await folderByRole(client, 'sent');
  if (!folder) return 'missing';
  let found = await findSentCopy(client, folder, self, mail);
  for (const wait of providerOf(client).sentCopyWaits) {
    if (found !== 'missing') break;
    await sleep(wait);
    found = await findSentCopy(client, folder, self, mail);
  }
  if (found !== 'missing') return found;
  try {
    await appendMessage(client, folder, full, ['\\Seen'], mail.messageId);
    return 'confirmed';
  } catch (error) {
    const text = String((error as { responseText?: string }).responseText ?? (error as Error).message ?? '');
    if (!/saved by smtp/i.test(text)) throw error;
    return (await findByMessageId(client, folder, mail.messageId)) ? 'confirmed' : 'likely';
  }
}

async function findSentCopy(client: ImapFlow, folder: Folder, self: string, mail: SentMail): Promise<SentCopy> {
  const mailbox = await openFolder(client, folder.path, { readOnly: true });
  if (mailbox.exists === 0) return 'missing';
  const recent = await client.fetchAll(`${Math.max(1, mailbox.exists - 9)}:${mailbox.exists}`, { uid: true, internalDate: true, headers: ['message-id', 'subject', 'to', 'cc'] });
  const others = new Set((recentSends.get(self) ?? []).map((item) => item.messageId));
  let result: SentCopy = 'missing';
  for (const item of recent) {
    const headers = parseHeaders(item.headers);
    const messageId = parseMessageIds(headers.get('message-id')?.[0])[0] ?? '';
    if (messageId === mail.messageId) return 'confirmed';
    // 服务器可能换掉了 Message-ID：两分钟内、主题和收件人都一样的，多半就是这封。刚发出的别的信不算
    const age = item.internalDate instanceof Date ? Math.abs(Date.now() - item.internalDate.getTime()) : Number.POSITIVE_INFINITY;
    const same = oneLine(headerText(headers, 'subject')) === oneLine(mail.subject) && audience(headerAddresses(headers, 'to'), headerAddresses(headers, 'cc')) === audience(mail.to, mail.cc);
    if (age < 120_000 && !others.has(messageId) && same) result = 'likely';
  }
  return result;
}

const audience = (...lists: MailAddress[][]): string => [...new Set(lists.flat().map((item) => item.address.toLowerCase()))].sort().join(' ');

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
