import './older-node.ts';
import { parentPort, workerData } from 'node:worker_threads';
import 'pdfjs-dist/legacy/build/pdf.worker.mjs';
import { getDocument, type PDFPageProxy } from 'pdfjs-dist/legacy/build/pdf.mjs';
import { characterMap } from './cmaps.ts';
import { layoutPage, type TextBox } from './layout.ts';

/** 读 PDF 的线程。单独放一个线程，是为了遇到坏文件或故意做得很复杂的文件时，主程序可以随时把它停掉。 */

export type PdfMessage = { type: 'pages'; total: number } | { type: 'page'; text: string | null } | { type: 'failed'; reason: 'password' | 'broken' };

export interface PdfJob {
  data: Uint8Array;
  maxPages: number;
  maxChars: number;
}

type Matrix = [number, number, number, number, number, number];

class CharacterMaps {
  async fetch({ kind, filename }: { kind: string; filename: string }): Promise<Uint8Array> {
    const data = kind === 'cMapUrl' ? characterMap(filename) : null;
    if (!data) throw new Error(`no ${filename}`);
    return data;
  }
}

async function main(): Promise<void> {
  const { data, maxPages, maxChars } = workerData as PdfJob;
  const send = (message: PdfMessage): void => parentPort!.postMessage(message);
  try {
    const document = await getDocument({ data, BinaryDataFactory: CharacterMaps, disableFontFace: true, useSystemFonts: false, useWasm: false, verbosity: 0 }).promise;
    send({ type: 'pages', total: document.numPages });
    let chars = 0;
    for (let number = 1; number <= Math.min(document.numPages, maxPages) && chars < maxChars; number++) {
      let text: string | null = null;
      try {
        const page = await document.getPage(number);
        text = await pageText(page);
        page.cleanup();
      } catch {
        // 一页坏了不影响其他页
      }
      chars += text?.length ?? 0;
      send({ type: 'page', text });
    }
  } catch (error) {
    send({ type: 'failed', reason: (error as Error).name === 'PasswordException' ? 'password' : 'broken' });
  }
}

async function pageText(page: PDFPageProxy): Promise<string> {
  const view = page.getViewport({ scale: 1 }).transform as Matrix;
  const { items } = await page.getTextContent();
  const boxes: TextBox[] = [];
  /** 竖着或斜着的字（水印、骑缝编号），放在这一页最后。 */
  const slanted: string[] = [];
  for (const item of items) {
    if (!('str' in item) || !item.str.trim()) continue;
    const [a, b, c, d, x, y] = multiply(view, item.transform as Matrix);
    const text = normalize(item.str);
    if (a <= 0 || Math.abs(b) > 0.1 * a) {
      slanted.push(text);
      continue;
    }
    boxes.push({ text, left: x, right: x + item.width, baseline: y, size: Math.hypot(c, d) });
  }
  const isImage = boxes.length + slanted.length === 0;
  const filled = await filledIn(page, view);
  // 扫描件上只叠了几个勾选框时，单独的方框没有意义，还会让人以为内容都读到了
  if (isImage && filled.every(({ text }) => text === '☐' || text === '☑')) return '';
  boxes.push(...filled);
  const text = [layoutPage(boxes), slanted.join(slanted.some((item) => item.length > 1) ? '\n' : '')].filter(Boolean).join('\n\n');
  return isImage ? `（这一页本身是图片，读不到；下面只是后来填写的内容）\n${text}` : text;
}

/** 填在表单里的内容和后加的文字批注不算页面文字，要另外取。 */
async function filledIn(page: PDFPageProxy, view: Matrix): Promise<TextBox[]> {
  const boxes: TextBox[] = [];
  for (const note of (await page.getAnnotations().catch(() => [])) as Record<string, unknown>[]) {
    const rect = note.rect as number[] | undefined;
    if (!rect || rect.length !== 4 || note.hidden || note.noView || note.password) continue;
    let text = '';
    if (note.subtype === 'FreeText') text = String((note.contentsObj as { str?: string } | undefined)?.str ?? '');
    else if (note.subtype === 'Widget') text = fieldText(note);
    if (!text.trim()) continue;
    const [left, , , bottom] = corners(view, rect);
    const size = Math.min(12, Math.max(6, Math.abs(rect[3]! - rect[1]!) * 0.7));
    text.split(/\r\n?|\n/).forEach((line, index) => {
      boxes.push({ text: normalize(line), left, right: left + (line.length * size) / 2, baseline: bottom - size * 0.3 + index * size * 1.2, size });
    });
  }
  return boxes;
}

function fieldText(note: Record<string, unknown>): string {
  if (note.fieldType === 'Btn') {
    // 单选框的选中值和自己的值相同，才是选中的那一个
    if (note.checkBox) return note.fieldValue === note.exportValue ? '☑' : '☐';
    if (note.radioButton) return note.buttonValue && note.fieldValue === note.buttonValue ? '☑' : '☐';
    return '';
  }
  const values = [note.fieldValue].flat().filter((value) => typeof value === 'string');
  // 下拉框里存的是内部代号，换成人看到的文字
  const options = (note.options ?? []) as { exportValue?: string; displayValue?: string }[];
  return values.map((value) => options.find((option) => option.exportValue === value)?.displayValue ?? value).join('、');
}

function corners(view: Matrix, rect: number[]): [number, number, number, number] {
  const [x1, y1] = point(view, rect[0]!, rect[1]!);
  const [x2, y2] = point(view, rect[2]!, rect[3]!);
  return [Math.min(x1, x2), Math.min(y1, y2), Math.max(x1, x2), Math.max(y1, y2)];
}

const point = ([a, b, c, d, e, f]: Matrix, x: number, y: number): [number, number] => [a * x + c * y + e, b * x + d * y + f];

function multiply(m: Matrix, n: Matrix): Matrix {
  const [e, f] = point(m, n[4], n[5]);
  return [m[0] * n[0] + m[2] * n[1], m[1] * n[0] + m[3] * n[1], m[0] * n[2] + m[2] * n[3], m[1] * n[2] + m[3] * n[3], e, f];
}

/** 浏览器打印出来的 PDF 常把「一」「日」这类字存成部首符号，看着一样但搜不到，换回普通汉字。 */
const normalize = (text: string): string => text.replace(/[\u2e9f\u2ef3\u2f00-\u2fd5\uf900-\ufaff]/g, (char) => char.normalize('NFKC'));

await main();
