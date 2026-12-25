/** 文字层面的小工具：清理、截断、折行还原、去掉引用的历史邮件。 */

/**
 * 去掉肉眼看不见的字符：零宽字符、文字方向控制符、Unicode 标签字符等。
 * 营销邮件用它们撑开预览文字，也可能被用来夹带人看不见的指令。
 */
export function stripInvisible(text: string): string {
  return (
    text
      // eslint-disable-next-line no-control-regex
      .replace(/[\u0000-\u0008\u000b\u000c\u000e-\u001f\u007f-\u009f]/g, '')
      .replace(/[\u00ad\u034f\u061c\u115f\u1160\u17b4\u17b5\u180e\u200b\u200c\u200e\u200f\u202a-\u202e\u2060-\u206f\u3164\ufeff\uffa0\ufff9-\ufffb]/g, '')
      .replace(/[\u{e0000}-\u{e0fff}]/gu, '')
      // 零宽连接符只在表情组合里有意义
      .replace(/(?<!\p{Extended_Pictographic}[\ufe0f\u{1f3fb}-\u{1f3ff}]?)\u200d|\u200d(?!\p{Extended_Pictographic})/gu, '')
  );
}

/** 统一换行、去掉行尾空格、把三行以上的空行收成一行。 */
export function tidyText(text: string): string {
  return text
    .replace(/\r\n?/g, '\n')
    .replace(/\u00a0/g, ' ')
    .split('\n')
    .map((line) => line.trimEnd())
    .join('\n')
    .replace(/\n{3,}/g, '\n\n')
    .replace(/^\n+|\n+$/g, '');
}

/** 单行显示用：换行和连续空白都收成一个空格。 */
export function oneLine(text: string): string {
  return stripInvisible(text).replace(/\s+/g, ' ').trim();
}

/** 截到最多 max 个字符，不会把一个表情或生僻字从中间切开。 */
export function truncate(text: string, max: number, ellipsis = '…'): string {
  if (text.length <= max) return text;
  return text.slice(0, safeCut(text, max)) + ellipsis;
}

/** 返回不会切断代理对的截断位置。 */
export function safeCut(text: string, position: number): number {
  if (position <= 0 || position >= text.length) return Math.max(0, Math.min(position, text.length));
  const code = text.charCodeAt(position);
  return code >= 0xdc00 && code <= 0xdfff ? position - 1 : position;
}

/** 搜索比对用：全角半角、大小写、空白都不区分。 */
export function foldForMatch(text: string): string {
  return stripInvisible(text).normalize('NFKC').toLowerCase().replace(/\s+/g, ' ').trim();
}

/** 还原 format=flowed 的软换行（RFC 3676）。 */
export function unwrapFlowed(text: string, delSp: boolean): string {
  const output: string[] = [];
  let buffer = '';
  let quoteDepth = -1;
  const flush = (): void => {
    if (quoteDepth >= 0) output.push(`${quoteDepth > 0 ? `${'>'.repeat(quoteDepth)} ` : ''}${buffer}`);
    buffer = '';
    quoteDepth = -1;
  };
  for (const raw of text.replace(/\r\n?/g, '\n').split('\n')) {
    let depth = 0;
    while (raw[depth] === '>') depth++;
    let line = raw.slice(depth);
    if (line.startsWith(' ')) line = line.slice(1);
    if (quoteDepth !== -1 && quoteDepth !== depth) flush();
    quoteDepth = depth;
    const isSignature = line === '-- ';
    const soft = line.endsWith(' ') && !isSignature;
    if (isSignature && buffer) {
      flush();
      quoteDepth = depth;
    }
    buffer += soft && delSp ? line.slice(0, -1) : line;
    if (!soft) flush();
  }
  flush();
  return output.join('\n');
}

const QUOTE_MARKERS: RegExp[] = [
  // QQ 邮箱、Foxmail
  /^[ \t>]*-{2,}\s*(?:原始邮件|原始郵件|原邮件|转发邮件|轉寄郵件|Original(?: Message)?|Original Email|Forwarded message)\s*-{2,}/im,
  // Outlook 中文 / 英文：发件人在前、紧跟发送时间
  /^[ \t>]*(?:发件人|寄件者|寄件人|From)\s*[:：].{0,300}\n(?:[ \t>]*\n)?[ \t>]*(?:发送时间|发送日期|日期|寄件日期|傳送時間|時間|时间|Sent|Date)\s*[:：]/im,
  // 网易、Gmail、Apple Mail：……写道：／On ... wrote:
  /^[ \t>]*(?:在\s?|于\s?|At\s|On\s)?[^\n]{0,200}(?:写道|寫道|编写|来信)\s*[:：][ \t]*$/im,
  /^[ \t>]*(?:On|At)\s[^\n]{4,200}(?:\n[^\n]{0,200})?\swrote\s*:[ \t]*$/im,
  /^[ \t>]*_{20,}[ \t]*$/m,
];

/**
 * 去掉邮件里引用的历史内容，只留这一封新写的部分。用在「看整个对话」时，
 * 因为历史内容在前面几封里已经有了。去掉后什么都不剩就返回原文。
 */
export function stripQuotedHistory(text: string): { text: string; removed: boolean } {
  let cut = text.length;
  for (const marker of QUOTE_MARKERS) {
    const match = marker.exec(text);
    if (match && match.index < cut) cut = match.index;
  }
  let kept = text.slice(0, cut);
  // 结尾成片的「> 」引用行也去掉；夹在中间的引用是对方逐条回复，保留。
  const lines = kept.split('\n');
  let end = lines.length;
  while (end > 0 && (/^\s*>/.test(lines[end - 1]!) || !lines[end - 1]!.trim())) end--;
  if (end < lines.length && lines.slice(end).some((line) => /^\s*>/.test(line))) kept = lines.slice(0, end).join('\n');

  kept = kept.trimEnd();
  if (!kept.trim()) return { text, removed: false };
  return { text: kept, removed: kept.length < text.trimEnd().length };
}

/** 按「字」粗略判断有没有中日韩文字，用来决定回复前缀用「回复：」还是「Re:」。 */
export function hasCjk(text: string): boolean {
  return /[\u3040-\u30ff\u3400-\u4dbf\u4e00-\u9fff\uac00-\ud7af\uf900-\ufaff]/.test(text);
}
