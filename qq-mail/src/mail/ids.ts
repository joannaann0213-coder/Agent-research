import type { ImapFlow, MailboxObject } from 'imapflow';
import { MailError } from '../errors.ts';
import { openFolder } from './client.ts';

/** 定位一封邮件：文件夹 + UIDVALIDITY + UID。 */
export interface MessageRef {
  folder: string;
  uidValidity: string;
  uid: number;
}

export function encodeId(ref: MessageRef): string {
  return `${Buffer.from(ref.folder).toString('base64url')}.${ref.uidValidity}.${ref.uid}`;
}

export function decodeId(id: string): MessageRef {
  const match = /^([A-Za-z0-9_-]{1,1000})\.(\d{1,20})\.(\d{1,10})$/.exec(id.trim());
  const folder = match ? Buffer.from(match[1]!, 'base64url').toString('utf8') : '';
  const uid = Number(match?.[3]);
  // eslint-disable-next-line no-control-regex
  if (!match || !folder || folder.includes('\ufffd') || /[\u0000-\u001f\u007f]/.test(folder) || uid < 1 || uid > 0xffffffff) {
    throw new MailError('invalid_id', '邮件编号不对。请用 search_messages 重新查，使用结果里的 id。');
  }
  return { folder, uidValidity: match[2]!, uid };
}

/** 服务器没报编号版本时用这个代替，这时没法核对编号有没有变。 */
const UNKNOWN_VALIDITY = '0';

/** 文件夹的编号版本。它变了，旧编号就可能指着别的信。 */
export const validityOf = (mailbox: MailboxObject): string => (/^\d+$/.test(String(mailbox.uidValidity)) ? String(mailbox.uidValidity) : UNKNOWN_VALIDITY);

/** 打开邮件所在的文件夹，并确认编号仍然有效。没法核对时，只读可以放行，改动和删除不行：可能会动到别的信。 */
export async function openMessageFolder(client: ImapFlow, ref: MessageRef, options: { readOnly: boolean }): Promise<MailboxObject> {
  const mailbox = await openFolder(client, ref.folder, options);
  const current = validityOf(mailbox);
  if (current !== ref.uidValidity && !(options.readOnly && current === UNKNOWN_VALIDITY)) {
    throw new MailError('invalid_id', '邮箱里的编号已经变化，这个 id 失效了。请用 search_messages 重新查。');
  }
  return mailbox;
}

/**
 * 把一批编号分组，改动邮件时一次处理一组。同一个文件夹里新旧编号混在一起时要分开：
 * 旧编号的数字现在可能指着另一封信。
 */
export function groupByFolder(ids: string[]): MessageRef[][] {
  const groups = new Map<string, MessageRef[]>();
  const seen = new Set<string>();
  for (const id of ids) {
    const ref = decodeId(id);
    const key = encodeId(ref);
    if (seen.has(key)) continue;
    seen.add(key);
    const place = `${ref.uidValidity}/${ref.folder}`;
    const group = groups.get(place);
    if (group) group.push(ref);
    else groups.set(place, [ref]);
  }
  return [...groups.values()];
}

export function messageGone(): MailError {
  return new MailError('not_found', '找不到这封邮件，可能已经被移动或删除。请用 search_messages 重新查。');
}
