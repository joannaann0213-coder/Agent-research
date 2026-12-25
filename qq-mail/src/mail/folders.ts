import type { ImapFlow } from 'imapflow';
import { MailError } from '../errors.ts';
import { oneLine } from '../mime/text.ts';

export type FolderRole = 'inbox' | 'sent' | 'drafts' | 'trash' | 'junk' | 'archive';

export interface Folder {
  /** 服务器上的完整路径，比如「其他文件夹/工作」。 */
  path: string;
  /** 给人看的名字，比如「收件箱」「工作」。 */
  label: string;
  role?: FolderRole;
}

const ROLE_LABEL: Record<FolderRole, string> = {
  inbox: '收件箱',
  sent: '已发送',
  drafts: '草稿箱',
  trash: '已删除',
  junk: '垃圾箱',
  archive: '归档',
};

/** 服务器标注的用途（RFC 6154）。 */
const SPECIAL_USE: Record<string, FolderRole> = {
  '\\sent': 'sent',
  '\\drafts': 'drafts',
  '\\trash': 'trash',
  '\\junk': 'junk',
  '\\archive': 'archive',
};

/** QQ 邮箱固定用这些英文名，不依赖服务器标注用途。 */
const QQ_NAMES: Record<string, FolderRole> = {
  inbox: 'inbox',
  'sent messages': 'sent',
  drafts: 'drafts',
  'deleted messages': 'trash',
  junk: 'junk',
};

const ALIASES: Record<string, FolderRole> = {
  inbox: 'inbox', 收件箱: 'inbox', 收件夹: 'inbox',
  sent: 'sent', 'sent messages': 'sent', 'sent mail': 'sent', 'sent items': 'sent', 已发送: 'sent', 已发送邮件: 'sent', 发件箱: 'sent', 已发邮件: 'sent',
  draft: 'drafts', drafts: 'drafts', 草稿: 'drafts', 草稿箱: 'drafts', 草稿夹: 'drafts',
  trash: 'trash', deleted: 'trash', 'deleted messages': 'trash', bin: 'trash', 已删除: 'trash', 已删除邮件: 'trash', 回收站: 'trash',
  junk: 'junk', spam: 'junk', 垃圾箱: 'junk', 垃圾邮件: 'junk', 垃圾邮件箱: 'junk',
  archive: 'archive', 归档: 'archive', 存档: 'archive',
};

const cache = new WeakMap<ImapFlow, Folder[]>();

export async function listFolders(client: ImapFlow, options: { refresh?: boolean } = {}): Promise<Folder[]> {
  const cached = cache.get(client);
  if (cached && !options.refresh) return cached;

  // 用标准的 LIST，不用早已废弃、各家实现不一的 XLIST
  client.capabilities.delete('XLIST');
  const entries = await client.list({ listOnly: true });
  const taken = new Set<FolderRole>();
  const folders: Folder[] = [];
  for (const byName of [true, false]) {
    // 先认 QQ 的固定名字，再认服务器标注，免得用户自建的「Sent」抢了位置
    for (const entry of entries) {
      const flags = [...entry.flags].map((flag) => flag.toLowerCase());
      if (flags.includes('\\noselect') || flags.includes('\\nonexistent')) continue;
      if (folders.some((folder) => folder.path === entry.path)) continue;
      const role = byName ? QQ_NAMES[entry.path.toLowerCase()] : flags.map((flag) => SPECIAL_USE[flag]).find(Boolean);
      if (byName && !role) continue;
      if (role && !taken.has(role)) {
        taken.add(role);
        folders.push({ path: entry.path, label: ROLE_LABEL[role], role });
      } else {
        folders.push({ path: entry.path, label: customLabel(entry.path, entry.delimiter || '/') });
      }
    }
  }
  const order: (FolderRole | undefined)[] = ['inbox', 'sent', 'drafts', undefined, 'archive', 'junk', 'trash'];
  folders.sort((a, b) => order.indexOf(a.role) - order.indexOf(b.role));
  cache.set(client, folders);
  return folders;
}

/** QQ 把自建文件夹都放在「其他文件夹」下面，显示时去掉这一层。 */
function customLabel(path: string, delimiter: string): string {
  const parts = path.split(delimiter).filter(Boolean);
  if (parts.length > 1 && /^(?:其他文件夹|其它文件夹|other folders?)$/i.test(parts[0]!)) parts.shift();
  return oneLine(parts.join('/')) || path;
}

const normalize = (value: string): string => value.normalize('NFKC').trim().toLowerCase();

/** 按用途、中文名、英文名或完整路径找文件夹。 */
export async function resolveFolder(client: ImapFlow, input: string): Promise<Folder> {
  const wanted = normalize(input);
  for (const refresh of [false, true]) {
    const folders = await listFolders(client, { refresh });
    const role = ALIASES[wanted];
    const found =
      folders.find((folder) => folder.path === input.trim()) ??
      (role ? folders.find((folder) => folder.role === role) : undefined) ??
      folders.find((folder) => normalize(folder.path) === wanted) ??
      folders.find((folder) => normalize(folder.label) === wanted) ??
      only(folders.filter((folder) => normalize(folder.label).split('/').at(-1) === wanted));
    if (found) return found;
  }
  const names = (await listFolders(client)).map((folder) => folder.label).slice(0, 60);
  throw new MailError('folder_not_found', `没有叫「${oneLine(input).slice(0, 60)}」的文件夹。现有：${names.join('、')}。`);
}

function only<T>(list: T[]): T | undefined {
  return list.length === 1 ? list[0] : undefined;
}

export async function folderByRole(client: ImapFlow, role: FolderRole): Promise<Folder | undefined> {
  return (await listFolders(client)).find((folder) => folder.role === role);
}

export async function folderByPath(client: ImapFlow, path: string): Promise<Folder> {
  const known = (await listFolders(client)).find((folder) => folder.path === path);
  return known ?? { path, label: customLabel(path, '/') };
}

/** 搜「全部」时看哪些文件夹：不含草稿、垃圾箱和已删除。 */
export function searchableFolders(folders: Folder[]): Folder[] {
  return folders.filter((folder) => folder.role !== 'drafts' && folder.role !== 'junk' && folder.role !== 'trash');
}
