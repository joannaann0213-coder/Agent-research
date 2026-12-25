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
  // 网易、Gmail、Apple Mail：……写道：／On ... wrote:。同一行里要有日期或邮箱地址，不然可能是正文自己的话
  /^(?=[^\n]{0,300}(?:@|\d[ \t]*[-/.年月:：][ \t]*\d))[^\n]{0,300}(?:写道|寫道|编写|来信)\s*[:：][ \t]*$/im,
  /^[ \t>]*(?:On|At)\s[^\n]{4,200}(?:\n[^\n]{0,200})?\swrote\s*:[ \t]*$/im,
  // Outlook 的分隔线，下面要紧跟发件人；单独一条横线常常是正文或签名里的
  /^[ \t>]*_{20,}[ \t]*\n(?:[ \t>]*\n)?[ \t>]*(?:发件人|寄件者|寄件人|From)\s*[:：]/im,
];

/** 引用的历史内容从第几个字开始；没有引用时等于全文长度。 */
function historyStart(text: string): number {
  let cut = text.length;
  for (const marker of QUOTE_MARKERS) {
    const match = marker.exec(text);
    if (match && match.index < cut) cut = match.index;
  }
  // 结尾成片的「> 」引用行也算；夹在中间的引用是对方逐条回复，保留。
  const lines = text.slice(0, cut).split('\n');
  let end = lines.length;
  while (end > 0 && (/^\s*>/.test(lines[end - 1]!) || !lines[end - 1]!.trim())) end--;
  return end < lines.length && lines.slice(end).some((line) => /^\s*>/.test(line)) ? lines.slice(0, end).join('\n').length : cut;
}

/**
 * 去掉邮件里引用的历史内容，只留这一封新写的部分。用在「看整个对话」时，
 * 因为历史内容在前面几封里已经有了。去掉后什么都不剩就返回原文。
 */
export function stripQuotedHistory(text: string): { text: string; removed: boolean } {
  const kept = text.slice(0, historyStart(text)).trimEnd();
  if (!kept.trim()) return { text, removed: false };
  return { text: kept, removed: kept.length < text.trimEnd().length };
}

/**
 * 草稿里引用的原邮件，没有就是空的。新写的信只认「原始邮件」分隔线：
 * 别的写法可能是用户自己的话，改正文时留下来，会把旧内容混进新的信里。
 */
export function draftHistory(text: string, isReply: boolean): string {
  const start = isReply ? historyStart(text) : (QUOTE_MARKERS[0]!.exec(text)?.index ?? text.length);
  return text.slice(start).trim();
}

/** 按「字」粗略判断有没有中日韩文字，用来决定回复前缀用「回复：」还是「Re:」。 */
export function hasCjk(text: string): boolean {
  return /[\u3040-\u30ff\u3400-\u4dbf\u4e00-\u9fff\uac00-\ud7af\uf900-\ufaff]/.test(text);
}
