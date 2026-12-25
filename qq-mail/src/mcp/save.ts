import { execFile } from 'node:child_process';
import { mkdir, open, writeFile } from 'node:fs/promises';
import { homedir } from 'node:os';
import { extname, join } from 'node:path';
import { MailError } from '../errors.ts';
import { oneLine, trimChars } from '../mime/text.ts';

export type SaveAttachment = (filename: string, content: Buffer) => Promise<string>;

/** 打开就可能运行程序、改系统设置或连到陌生电脑的文件类型，不替用户保存。 */
const RUNNABLE = new Set(
  [
    // Windows 的程序、脚本和安装包
    'exe com scr pif bat cmd ps1 psm1 psd1 ps1xml vb vbs vbe js jse mjs ws wsf wsh wsc sct hta msi msp mst msu msix msixbundle appx appxbundle appinstaller application gadget cpl msc dll ocx sys drv xll wll xbap jar jnlp py pyw pyz pyzw',
    // Windows 的快捷方式、设置和磁盘映像
    'lnk url website scf shb shs reg inf ins isp chm hlp theme themepack deskthemepack rdp appref-ms settingcontent-ms library-ms search-ms searchconnector-ms diagcab iso img vhd vhdx',
    // macOS、iOS
    'app command tool terminal workflow action scpt scptd applescript pkg mpkg dmg webloc fileloc inetloc afploc mobileconfig kext prefpane',
    // Linux、安卓
    'sh bash zsh csh ksh fish run desktop appimage deb rpm snap flatpakref apk',
  ].flatMap((list) => list.split(' ')),
);

/** 存进「下载」文件夹。文件名是发件人起的，要先清理干净。 */
export function createSaver(folder = join(homedir(), 'Downloads')): SaveAttachment {
  return async (filename, content) => {
    const name = safeFilename(filename);
    const extension = extname(name).slice(1).toLowerCase();
    if (RUNNABLE.has(extension)) throw new MailError('unsupported', `「${name}」这类文件一打开就可能运行程序或改动电脑设置，为了安全没有保存。确实需要的话，请用户自己到 QQ 邮箱里下载。`);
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
  const name = trimChars(
    oneLine(filename)
      .normalize('NFC')
      // eslint-disable-next-line no-control-regex
      .replace(/[\\/:*?"<>|\u0000-\u001f\u007f\u200b-\u200f\u202a-\u202e\u2066-\u2069]/g, '_'),
    /[.\s]/,
  );
  const extension = extname(name).slice(0, 20);
  let base = name.slice(0, Math.min(name.length - extname(name).length, 180));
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
