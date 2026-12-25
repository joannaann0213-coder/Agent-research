/**
 * PDF 里没有「行」和「表格」，只有一块块带坐标的文字，存放顺序也常常是乱的
 * （比如发票先画完所有栏目名，再画所有内容）。这里按位置拼回一行行，左右、上下关系才对得上。
 */

export interface TextBox {
  text: string;
  /** 左右边和基线的位置，原点在页面左上角。 */
  left: number;
  right: number;
  baseline: number;
  /** 字号。 */
  size: number;
}

interface Line {
  boxes: TextBox[];
  baseline: number;
  size: number;
}

const WIDE = /[\u1100-\u115f\u2e80-\u303e\u3041-\ua4cf\ua960-\ua97f\uac00-\ud7a3\uf900-\ufaff\ufe30-\ufe6f\uff00-\uff60\uffe0-\uffe6]|[\u{1f300}-\u{1faff}\u{20000}-\u{3fffd}]/u;

/** 显示宽度：汉字算 2，字母数字算 1。 */
export function displayWidth(text: string): number {
  let width = 0;
  for (const char of text) width += WIDE.test(char) ? 2 : 1;
  return width;
}

export function layoutPage(boxes: TextBox[]): string {
  const usable = boxes.filter((box) => box.text.trim() && box.size > 0 && Number.isFinite(box.left + box.right + box.baseline + box.size));
  if (usable.length === 0) return '';
  const unit = median(usable.map((box) => box.size)) / 2;
  return readingBlocks(toLines(usable), unit)
    .map((lines) => renderBlock(lines, unit))
    .join('\n\n');
}

/** 基线差不多高的算一行。上标、下标比正文小，跟着正文走。 */
function toLines(boxes: TextBox[]): Line[] {
  const lines: Line[] = [];
  for (const box of boxes.toSorted((a, b) => a.baseline - b.baseline || a.left - b.left)) {
    const line = lines.at(-1);
    if (line && box.baseline - line.baseline <= 0.4 * Math.max(line.size, box.size)) {
      line.boxes.push(box);
      if (box.size > line.size) {
        line.size = box.size;
        line.baseline = box.baseline;
      }
    } else lines.push({ boxes: [box], baseline: box.baseline, size: box.size });
  }
  for (const line of lines) line.boxes.sort((a, b) => a.left - b.left);
  return lines;
}

/** 两栏排版的文章要先读完左栏再读右栏。表格和表单不能这样拆，所以只在两边都是成段的长文字时才分栏。 */
function readingBlocks(lines: Line[], unit: number): Line[][] {
  const { left, right } = extent(lines);
  let middle = 0;
  let crossing = Infinity;
  for (let step = 0; step <= 20; step++) {
    // 从正中间往两边找，取穿过它的文字最少的竖线
    const x = left + (right - left) * (0.5 + (step % 2 ? -1 : 1) * Math.ceil(step / 2) * 0.02);
    const count = lines.reduce((sum, line) => sum + (crosses(line, x) ? 1 : 0), 0);
    if (count < crossing) {
      crossing = count;
      middle = x;
    }
  }

  const blocks: Line[][] = [];
  let plain: Line[] = [];
  let candidate: Line[] = [];
  const flush = (): void => {
    const sides = [half(candidate, (box) => box.right <= middle), half(candidate, (box) => box.left >= middle)];
    if (sides.every((side) => isProse(side, unit))) {
      if (plain.length > 0) blocks.push(plain);
      blocks.push(...sides);
      plain = [];
    } else plain.push(...candidate);
    candidate = [];
  };
  for (const line of lines) {
    if (!crosses(line, middle)) candidate.push(line);
    else {
      flush();
      plain.push(line);
    }
  }
  flush();
  if (plain.length > 0) blocks.push(plain);
  return blocks;
}

const crosses = (line: Line, x: number): boolean => line.boxes.some((box) => box.left < x && box.right > x);

function half(lines: Line[], keep: (box: TextBox) => boolean): Line[] {
  return lines.map((line) => ({ ...line, boxes: line.boxes.filter(keep) })).filter((line) => line.boxes.length > 0);
}

/** 至少 6 行，而且多数行又长又几乎排满，才算成段的文字。 */
function isProse(lines: Line[], unit: number): boolean {
  if (lines.length < 6) return false;
  const { left, right } = extent(lines);
  const full = lines.filter((line) => {
    const own = extent([line]);
    const covered = line.boxes.reduce((sum, box) => sum + box.right - box.left, 0);
    return own.right - own.left >= 0.8 * (right - left) && covered >= 0.8 * (own.right - own.left) && covered >= 24 * unit;
  });
  return full.length >= 0.6 * lines.length;
}

function extent(lines: Line[]): { left: number; right: number } {
  let left = Infinity;
  let right = -Infinity;
  for (const { boxes } of lines) {
    for (const box of boxes) {
      left = Math.min(left, box.left);
      right = Math.max(right, box.right);
    }
  }
  return { left, right };
}

function renderBlock(lines: Line[], unit: number): string {
  const { left } = extent(lines);
  const pitch = median(lines.slice(1).map((line, index) => line.baseline - lines[index]!.baseline));
  const output: string[] = [];
  lines.forEach((line, index) => {
    const above = lines[index - 1];
    if (above && line.baseline - above.baseline > 1.7 * Math.max(pitch, line.size)) output.push('');
    output.push(renderLine(line, left, unit));
  });
  return output.join('\n');
}

/** 隔得远的文字用空格垫到原来的位置，这样表格的各列大致对齐。 */
function renderLine(line: Line, origin: number, unit: number): string {
  let text = '';
  let width = 0;
  let previous: TextBox | null = null;
  for (const box of line.boxes) {
    // 有的软件把同一段字错开一点画两遍，当作加粗
    if (previous && box.text === previous.text && box.left - previous.left < 0.3 * box.size) continue;
    const gap: number = previous ? box.left - previous.right : Infinity;
    const size = Math.min(box.size, line.size);
    let pad = 0;
    if (gap > 1.5 * size) pad = Math.min(120, Math.max(previous ? 2 : 0, Math.round((box.left - origin) / unit) - width));
    else if (gap > 0.15 * size && !/\s$/.test(text) && !/^\s/.test(box.text)) {
      // 汉字之间的小空隙是排版拉开的，不是空格
      const tight = WIDE.test(text.slice(-1)) && WIDE.test(box.text.slice(0, 1));
      pad = tight && gap < size ? 0 : 1;
    }
    text += ' '.repeat(pad) + box.text;
    width += pad + displayWidth(box.text);
    previous = box;
  }
  return text.trimEnd();
}

/** 中位数。个数是偶数时取小的那个：行距和字号里，偏大的多半是段落间隔和标题。 */
function median(values: number[]): number {
  if (values.length === 0) return 0;
  return values.toSorted((a, b) => a - b)[Math.floor((values.length - 1) / 2)]!;
}
