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
    .replace(/\r\n?|[\u2028\u2029]/g, '\n')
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

/**
 * 去掉两头符合条件的字符。写成「结尾的一串」这种正则时，
 * 文字中间有很长一串同样的字符就会非常慢，所以从两头逐个看。
 */
export function trimChars(text: string, char: RegExp): string {
  let start = 0;
  let end = text.length;
  while (end > start && char.test(text[end - 1]!)) end--;
  while (start < end && char.test(text[start]!)) start++;
  return text.slice(start, end);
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

// 引用原邮件的几种开头。都只看单独一行，行首的「>」和空格已经去掉。
/** QQ 邮箱、Foxmail。 */
const DASHED = /^-{2,}\s*(?:原始邮件|原始郵件|原邮件|转发邮件|轉寄郵件|Original(?: Message| Email)?|Forwarded message)\s*-{2,}/i;
/** Outlook：发件人在前，下一行是发送时间。 */
const SENDER = /^(?:发件人|寄件者|寄件人|From)\s*[:：]/i;
const SENT_AT = /^(?:发送时间|发送日期|日期|寄件日期|傳送時間|時間|时间|Sent|Date)\s*[:：]/i;
/** 网易、Gmail、Apple Mail：……写道：。同一行里要有日期或邮箱地址，不然可能是正文自己的话。 */
const WROTE = /(?:写道|寫道|编写|来信)\s*[:：]$/;
const DATE_OR_ADDRESS = /@|\d[ \t]*[-/.年月:：][ \t]*\d/;
/** On ... wrote:，常常折成两三行。 */
const ON = /^(?:On|At)\s/i;
const ON_WROTE = /^(?:On|At)\s.{4,600}\swrote\s*:$/i;

const LINE_START = 600;
const bareLine = (line: string | undefined): string => (line ?? '').slice(0, LINE_START).replace(/^[ \t>]+/, '').trimEnd();

/** 引用原邮件的开头占几行；这一行不是开头时返回 0。 */
function markerLines(lines: string[], index: number): number {
  const line = bareLine(lines[index]);
  if (!line) return 0;
  if (DASHED.test(line)) return 1;
  const next = (): string => bareLine(lines[index + 1]) || bareLine(lines[index + 2]);
  if (SENDER.test(line)) return SENT_AT.test(next()) ? 1 : 0;
  // Outlook 的分隔线，下面要紧跟发件人；单独一条横线常常是正文或签名里的
  if (/^_{20,}$/.test(line)) return SENDER.test(next()) ? 1 : 0;
  if (line.length <= 300 && WROTE.test(line) && DATE_OR_ADDRESS.test(line)) return 1;
  if (!ON.test(line)) return 0;
  let joined = line;
  for (let count = 1; count <= 3; count++) {
    if (ON_WROTE.test(joined)) return count;
    joined += ` ${bareLine(lines[index + count])}`;
  }
  return 0;
}

/** 引用的历史内容从第几行开始；没有引用时等于总行数。 */
function historyLine(lines: string[]): number {
  let cut = 0;
  while (cut < lines.length && markerLines(lines, cut) === 0) cut++;
  // 结尾成片的「> 」引用行也算；夹在中间的引用是对方逐条回复，保留。
  let end = cut;
  while (end > 0 && (/^\s*>/.test(lines[end - 1]!) || !lines[end - 1]!.trim())) end--;
  return lines.slice(end, cut).some((line) => /^\s*>/.test(line)) ? end : cut;
}

/**
 * 把正文分成这一封新写的部分，和下面引用的历史内容。
 * 只有引用、没有新写的话时，整封都算新写的。
 */
export function splitHistory(text: string): { own: string; history: string } {
  const lines = text.split('\n');
  const at = historyLine(lines);
  const own = lines.slice(0, at).join('\n').trimEnd();
  return own.trim() ? { own, history: lines.slice(at).join('\n').trim() } : { own: text, history: '' };
}

/**
 * 草稿里引用的原邮件，没有就是空的。新写的信只认「原始邮件」分隔线：
 * 别的写法可能是用户自己的话，改正文时留下来，会把旧内容混进新的信里。
 */
export function draftHistory(text: string, isReply: boolean): string {
  const lines = text.split('\n');
  const found = isReply ? historyLine(lines) : lines.findIndex((line) => DASHED.test(bareLine(line)));
  return found === -1 ? '' : lines.slice(found).join('\n').trim();
}

/** 比对两行话是不是一样：不管引用符号、空格、大小写和链接编号。没有文字的行返回空字符串。 */
export function lineKey(line: string): string {
  const key = foldForMatch(line.replace(/^[ \t>]+/, '').replace(/\[链接\d+\]/g, ''));
  return /[\p{L}\p{N}]/u.test(key) ? key : '';
}

const HISTORY_HEADER = /^(?:发件人|寄件者|寄件人|发送时间|发送日期|日期|寄件日期|傳送時間|時間|时间|收件人|收件者|抄送|副本|主题|主旨|主題|附件|from|sent|date|to|cc|subject|reply-to|attachments?)\s*:/;

/**
 * 引用的历史内容是不是每一句都已经在前面出现过（known 是 lineKey 的集合）。
 * 只要有一句没出现过，就不能省略：可能是对方在引用里逐条写了答复，
 * 也可能被引用的那封没有列出来。
 */
export function historyKnown(history: string, known: Set<string>): boolean {
  const lines = history.split('\n');
  let inHeader = false;
  for (let index = 0; index < lines.length; index++) {
    const marker = markerLines(lines, index);
    if (marker > 0) {
      inHeader = true;
      index += marker - 1;
      continue;
    }
    const key = lineKey(lines[index]!);
    if (!key || (inHeader && HISTORY_HEADER.test(key))) continue;
    inHeader = false;
    if (!known.has(key)) return false;
  }
  return true;
}

/** 按「字」粗略判断有没有中日韩文字，用来决定回复前缀用「回复：」还是「Re:」。 */
export function hasCjk(text: string): boolean {
  return /[\u3040-\u30ff\u3400-\u4dbf\u4e00-\u9fff\uac00-\ud7af\uf900-\ufaff]/.test(text);
}
