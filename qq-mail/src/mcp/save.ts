import { execFile } from 'node:child_process';
import { mkdir, open, writeFile } from 'node:fs/promises';
import { homedir } from 'node:os';
import { extname, join } from 'node:path';
import { MailError } from '../errors.ts';
import { oneLine } from '../mime/text.ts';

export type SaveAttachment = (filename: string, content: Buffer) => Promise<string>;

/** 打开就会运行的文件类型，不替用户保存。 */
const RUNNABLE = new Set(
  'exe com scr pif bat cmd ps1 psm1 vbs vbe js jse wsf wsh hta msi msp msix appx appxbundle cpl reg lnk url inf jar sh bash zsh command tool app pkg dmg workflow terminal scpt applescript desktop appimage deb rpm apk iso img vhd vhdx chm gadget application settingcontent-ms'.split(' '),
);

/** 存进「下载」文件夹。文件名是发件人起的，要先清理干净。 */
export function createSaver(folder = join(homedir(), 'Downloads')): SaveAttachment {
  return async (filename, content) => {
    const name = safeFilename(filename);
    const extension = extname(name).slice(1).toLowerCase();
    if (RUNNABLE.has(extension)) throw new MailError('unsupported', `「${name}」是能直接运行的程序，为了安全没有保存。确实需要的话，请用户自己到 QQ 邮箱里下载。`);
    await mkdir(folder, { recursive: true });
    const base = extension ? name.slice(0, -extension.length - 1) : name;
    for (let i = 0; i < 1000; i++) {
      const path = join(folder, i === 0 ? name : `${base} (${i})${extension ? `.${extension}` : ''}`);
      try {
        // wx：文件已存在就失败，绝不覆盖，也不会顺着别人放好的快捷方式写到别处
        const file = await open(path, 'wx', 0o600);
        try {
          await file.writeFile(content);
        } finally {
          await file.close();
        }
        await markFromInternet(path);
        return path;
      } catch (error) {
        if ((error as NodeJS.ErrnoException).code !== 'EEXIST') throw new MailError('mail_error', `没能保存到「下载」文件夹：${(error as NodeJS.ErrnoException).code ?? '未知错误'}。`, { cause: error });
      }
    }
    throw new MailError('mail_error', '「下载」文件夹里同名文件太多，没有保存。');
  };
}

export function safeFilename(filename: string): string {
  const name = oneLine(filename)
    .normalize('NFC')
    // eslint-disable-next-line no-control-regex
    .replace(/[\\/:*?"<>|\u0000-\u001f\u007f\u200b-\u200f\u202a-\u202e\u2066-\u2069]/g, '_')
    .replace(/^[.\s]+|[.\s]+$/g, '');
  const extension = extname(name).slice(0, 20);
  let base = name.slice(0, name.length - extname(name).length);
  while (Buffer.byteLength(base) > 180) base = base.slice(0, -1);
  if (/^(?:con|prn|aux|nul|com\d|lpt\d)$/i.test(base)) base = `_${base}`;
  return `${base || '附件'}${extension}`;
}

/** 和浏览器下载一样，给文件加上「来自互联网」的标记，让系统和 Office 打开时先提醒。 */
async function markFromInternet(path: string): Promise<void> {
  if (process.platform === 'win32') await writeFile(`${path}:Zone.Identifier`, '[ZoneTransfer]\r\nZoneId=3\r\n').catch(() => {});
  if (process.platform === 'darwin') {
    const time = Math.floor(Date.now() / 1000).toString(16);
    await new Promise<void>((resolve) => execFile('/usr/bin/xattr', ['-w', 'com.apple.quarantine', `0081;${time};Claude;`, path], { timeout: 3000 }, () => resolve()));
  }
}
