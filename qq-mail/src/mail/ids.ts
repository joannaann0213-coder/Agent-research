import type { ImapFlow, MailboxObject } from 'imapflow';
import { MailError } from '../errors.ts';
import type { Provider } from '../providers.ts';
import { openFolder } from './client.ts';

/** 定位一封邮件：文件夹 + UIDVALIDITY + UID。 */
export interface MessageRef {
  folder: string;
  uidValidity: string;
  uid: number;
}

/**
 * 标明编号是哪个邮箱的。两个邮箱都连着时，工具名一模一样，AI 可能拿着这边的编号去那边用，
 * 动到另一封信。QQ 邮箱最早，编号前面什么都没有。
 */
const prefixOf = ({ base }: Provider): string => (base ? `${base.slice(1)}.` : '');

export function encodeId(ref: MessageRef, provider: Provider): string {
  return `${prefixOf(provider)}${Buffer.from(ref.folder).toString('base64url')}.${ref.uidValidity}.${ref.uid}`;
}

export function decodeId(id: string, provider: Provider): MessageRef {
  const [, prefix = '', rest = ''] = /^(\d+\.(?=(?:[^.]+\.){2}))?(.*)$/s.exec(id.trim()) ?? [];
  const match = /^([A-Za-z0-9_-]{1,1000})\.(\d{1,20})\.(\d{1,10})$/.exec(rest);
  if (match && prefix !== prefixOf(provider)) throw new MailError('invalid_id', `这是另一个邮箱的邮件编号，不能用在 ${provider.name}里。请用 ${provider.name}的 search_messages 重新查。`);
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
export function groupByFolder(ids: string[], provider: Provider): MessageRef[][] {
  const groups = new Map<string, MessageRef[]>();
  const seen = new Set<string>();
  for (const id of ids) {
    const ref = decodeId(id, provider);
    const key = encodeId(ref, provider);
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
