import { decodeEntities } from './html.ts';
import { tidyText } from './text.ts';
import { ZipReader } from './zip.ts';

/** 从 Word、Excel、PPT（2007 以后的格式）里取出文字。排版、图片和图表不取。 */

type OfficeKind = 'docx' | 'xlsx' | 'pptx';

const MAX_ROWS_PER_SHEET = 3000;
const MAX_COLUMNS = 200;
const MAX_SHEETS = 100;
const MAX_SLIDES = 500;

export function officeToText(bytes: Buffer): { kind: OfficeKind; text: string } | null {
  let zip: ZipReader;
  try {
    zip = new ZipReader(bytes);
  } catch {
    return null;
  }
  const names = new Set(zip.names());
  if (names.has('word/document.xml')) return { kind: 'docx', text: tidyText(wordText(zip.text('word/document.xml'), 'w')) };
  if (names.has('xl/workbook.xml')) return { kind: 'xlsx', text: tidyText(workbookText(zip)) };
  if (names.has('ppt/presentation.xml')) return { kind: 'pptx', text: tidyText(slidesText(zip)) };
  return null;
}

interface XmlToken {
  name: string;
  open: boolean;
  close: boolean;
  attributes: string;
  text: string;
}

function* tokens(xml: string): Generator<XmlToken> {
  let i = 0;
  while (i < xml.length) {
    const lt = xml.indexOf('<', i);
    if (lt === -1) return;
    if (lt > i) yield { name: '', open: false, close: false, attributes: '', text: decodeEntities(xml.slice(i, lt)) };
    const gt = xml.indexOf('>', lt);
    if (gt === -1) return;
    i = gt + 1;
    const first = xml[lt + 1];
    if (first === '?' || first === '!') continue;
    const closing = first === '/';
    const body = xml.slice(lt + (closing ? 2 : 1), xml[gt - 1] === '/' ? gt - 1 : gt);
    const space = body.search(/\s/);
    yield {
      name: space === -1 ? body : body.slice(0, space),
      open: !closing,
      close: closing || xml[gt - 1] === '/',
      attributes: space === -1 ? '' : body.slice(space),
      text: '',
    };
  }
}

const patterns = new Map<string, RegExp>();

function attribute(attributes: string, name: string): string {
  let pattern = patterns.get(name);
  if (!pattern) {
    pattern = new RegExp(`(?:^|\\s)${name}\\s*=\\s*(?:"([^"]*)"|'([^']*)')`);
    patterns.set(name, pattern);
  }
  const match = pattern.exec(attributes);
  return match ? decodeEntities(match[1] ?? match[2] ?? '', true) : '';
}

/** Word 正文和 PPT 页面的结构很像，只是标签前缀不同。表格每行写成「甲 | 乙」。 */
function wordText(xml: string, prefix: 'w' | 'a'): string {
  const lines: string[] = [];
  // 表格里可以再套表格，所以行和格子都一层层记
  const rows: string[][] = [];
  const cells: string[][] = [];
  let line = '';
  let inText = false;
  let fallback = 0;
  const cellText = (cell: string[]): string => cell.filter(Boolean).join(' / ');
  for (const token of tokens(xml)) {
    if (!token.name) {
      if (inText && fallback === 0) line += token.text;
      continue;
    }
    // 文本框会按新旧两种格式各存一份，内容一样，只取新的
    if (token.name === 'mc:Fallback') fallback = Math.max(0, fallback + (token.open ? 1 : 0) - (token.close ? 1 : 0));
    const [namespace, name] = token.name.split(':');
    if (namespace !== prefix || fallback > 0) continue;
    if (name === 't') inText = token.open && !token.close;
    else if (name === 'tab' && token.open && !inText) line += '\t';
    else if ((name === 'br' || name === 'cr') && token.open) line += '\n';
    else if (name === 'tr') {
      if (token.open && !token.close) rows.push([]);
      else if (token.close) {
        const row = rows.pop();
        if (row?.some(Boolean)) lines.push(row.join(' | '));
      }
    } else if (name === 'tc') {
      if (token.open && !token.close) cells.push([]);
      else if (token.close) rows.at(-1)?.push(cellText(cells.pop() ?? []));
    } else if (name === 'tbl' && token.open && !token.close) {
      // 格子里又开始一张表：先把外面这一行已有的内容写出来，顺序才对，也不会丢
      const row = rows.at(-1);
      const cell = cells.at(-1);
      if (row && cell) {
        const before = [...row.splice(0), cellText(cell.splice(0))];
        if (before.some(Boolean)) lines.push(before.join(' | '));
      }
    } else if (name === 'p' && token.close) {
      const cell = cells.at(-1);
      if (cell) cell.push(line.replace(/\s+/g, ' ').trim());
      else lines.push(line);
      line = '';
    }
  }
  if (line) lines.push(line);
  return lines.join('\n');
}

function relations(xml: string): Map<string, string> {
  const map = new Map<string, string>();
  for (const token of tokens(xml)) {
    if (token.name === 'Relationship') map.set(attribute(token.attributes, 'Id'), attribute(token.attributes, 'Target'));
  }
  return map;
}

const resolveTarget = (base: string, target: string): string => (target.startsWith('/') ? target.slice(1) : `${base}/${target.replace(/^\.\//, '')}`);

function slidesText(zip: ZipReader): string {
  const targets = relations(zip.text('ppt/_rels/presentation.xml.rels'));
  let slides: string[] = [];
  for (const token of tokens(zip.text('ppt/presentation.xml'))) {
    if (token.name !== 'p:sldId' || !token.open) continue;
    const target = targets.get(attribute(token.attributes, 'r:id'));
    if (target) slides.push(resolveTarget('ppt', target));
  }
  if (slides.length === 0) slides = zip.names().filter((name) => /^ppt\/slides\/slide\d+\.xml$/.test(name)).sort((a, b) => a.localeCompare(b, 'en', { numeric: true }));
  const pages = slides.slice(0, MAX_SLIDES).map((path, index) => `【第 ${index + 1} 页】\n${wordText(zip.text(path), 'a')}`);
  if (slides.length > MAX_SLIDES) pages.push(`（共 ${slides.length} 页，这里只取前 ${MAX_SLIDES} 页）`);
  return pages.join('\n\n');
}

function workbookText(zip: ZipReader): string {
  const shared = sharedStrings(zip.text('xl/sharedStrings.xml'));
  const { formats, date1904 } = { formats: cellFormats(zip.text('xl/styles.xml')), date1904: /date1904="(?:1|true)"/.test(zip.text('xl/workbook.xml')) };
  const targets = relations(zip.text('xl/_rels/workbook.xml.rels'));
  const output: string[] = [];
  let index = 0;
  for (const token of tokens(zip.text('xl/workbook.xml'))) {
    if (token.name.replace(/^\w+:/, '') !== 'sheet' || !token.open) continue;
    index++;
    if (index > MAX_SHEETS) continue;
    const name = attribute(token.attributes, 'name') || `Sheet${index}`;
    const hidden = attribute(token.attributes, 'state').startsWith('hidden') || attribute(token.attributes, 'state') === 'veryHidden';
    const target = targets.get(attribute(token.attributes, 'r:id')) ?? `worksheets/sheet${index}.xml`;
    const rows = sheetRows(zip.text(resolveTarget('xl', target)), shared, formats, date1904);
    output.push(`【工作表：${name}${hidden ? '（隐藏）' : ''}】\n${rows.join('\n') || '（空）'}`);
  }
  if (index > MAX_SHEETS) output.push(`（共 ${index} 张工作表，这里只取前 ${MAX_SHEETS} 张）`);
  return output.join('\n\n');
}

function sharedStrings(xml: string): string[] {
  const strings: string[] = [];
  let current = '';
  let inText = false;
  let phonetic = false;
  for (const token of tokens(xml)) {
    const name = token.name.replace(/^\w+:/, '');
    if (!token.name) {
      if (inText && !phonetic) current += token.text;
    } else if (name === 't') inText = token.open && !token.close;
    else if (name === 'rPh') phonetic = token.open && !token.close;
    else if (name === 'si') {
      if (token.close) strings.push(current);
      current = '';
    }
  }
  return strings;
}

type CellFormat = 'number' | 'date' | 'time' | 'datetime' | 'duration' | 'percent';

function cellFormats(xml: string): CellFormat[] {
  const custom = new Map<number, string>();
  const formats: CellFormat[] = [];
  let inCellFormats = false;
  for (const token of tokens(xml)) {
    const name = token.name.replace(/^\w+:/, '');
    if (name === 'numFmt' && token.open) custom.set(Number(attribute(token.attributes, 'numFmtId')), attribute(token.attributes, 'formatCode'));
    else if (name === 'cellXfs') inCellFormats = token.open && !token.close;
    else if (name === 'xf' && token.open && inCellFormats) {
      const id = Number(attribute(token.attributes, 'numFmtId'));
      formats.push(classifyFormat(id, custom.get(id)));
    }
  }
  return formats;
}

function classifyFormat(id: number, fullCode: string | undefined): CellFormat {
  if (fullCode !== undefined) {
    // Excel 自己最多允许 255 个字
    const code = fullCode.slice(0, 500);
    // [h]:mm 是累计时长，可以超过 24 小时
    if (/\[(?:h+|m+|s+)\]/i.test(code.replace(/"[^"]*"|\\./g, ''))) return 'duration';
    const bare = code.replace(/"[^"]*"|\\.|\[[^\]]*\]|[_*]./g, '').toLowerCase();
    if (bare.includes('%')) return 'percent';
    const hasDate = /[yd年日]/.test(bare) || /m{3,}/.test(bare);
    const hasTime = /[hs]/.test(bare);
    if (hasDate) return hasTime ? 'datetime' : 'date';
    return hasTime ? 'time' : 'number';
  }
  if (id === 9 || id === 10) return 'percent';
  if (id === 22) return 'datetime';
  if (id === 46) return 'duration';
  if ((id >= 18 && id <= 21) || (id >= 45 && id <= 47) || (id >= 32 && id <= 35) || id === 55 || id === 56) return 'time';
  if ((id >= 14 && id <= 17) || (id >= 27 && id <= 31) || id === 36 || (id >= 50 && id <= 58)) return 'date';
  return 'number';
}

function sheetRows(xml: string, shared: string[], formats: CellFormat[], date1904: boolean): string[] {
  const rows: string[] = [];
  let cells: string[] = [];
  let column = 0;
  let type = '';
  let style = 0;
  let value = '';
  let capture = false;
  let widest = 0;
  for (const token of tokens(xml)) {
    if (!token.name) {
      if (capture) value += token.text;
      continue;
    }
    const name = token.name.replace(/^\w+:/, '');
    if (name === 'v' || name === 't') capture = token.open && !token.close;
    else if (name === 'c') {
      if (token.open) {
        const reference = /^([A-Z]+)/.exec(attribute(token.attributes, 'r'))?.[1];
        column = reference ? columnIndex(reference) : column + 1;
        type = attribute(token.attributes, 't');
        style = Number(attribute(token.attributes, 's') || 0);
        value = '';
      }
      if (token.close) {
        if (value.trim() !== '') {
          widest = Math.max(widest, column + 1);
          if (column < MAX_COLUMNS) cells[column] = cellText(value, type, formats[style] ?? 'number', shared, date1904);
        }
        value = '';
      }
    } else if (name === 'row') {
      if (token.open) {
        cells = [];
        column = -1;
      }
      if (!token.close) continue;
      const line = Array.from(cells, (cell) => oneCell(cell ?? '')).join(' | ').trimEnd();
      if (line.replace(/[|\s]/g, '')) rows.push(line);
      if (rows.length >= MAX_ROWS_PER_SHEET) {
        rows.push(`（后面还有内容，这里只取前 ${MAX_ROWS_PER_SHEET} 行）`);
        break;
      }
    } else if (name === 'sheetData' && token.close) break;
  }
  if (widest > MAX_COLUMNS) rows.push(`（这张表有 ${widest} 列，这里只取前 ${MAX_COLUMNS} 列）`);
  return rows;
}

/** 格子里的换行写成「 / 」，竖线换个写法，免得和分隔用的混在一起。 */
const oneCell = (cell: string): string =>
  cell
    .split('\n')
    .map((part) => part.trim())
    .filter(Boolean)
    .join(' / ')
    .replaceAll('|', '¦');

function columnIndex(letters: string): number {
  let index = 0;
  for (const letter of letters) index = index * 26 + letter.charCodeAt(0) - 64;
  return index - 1;
}

function cellText(value: string, type: string, format: CellFormat, shared: string[], date1904: boolean): string {
  if (type === 's') return shared[Number(value)] ?? '';
  if (type === 'b') return value === '1' ? 'TRUE' : 'FALSE';
  if (type === 'str' || type === 'inlineStr' || type === 'e' || type === 'd') return value;
  const number = Number(value);
  if (!Number.isFinite(number)) return value;
  if (format === 'percent') return `${trimNumber(number * 100)}%`;
  if (format === 'number') return trimNumber(number);
  if (format === 'duration') return duration(number);
  return excelDate(number, format, date1904);
}

/** 去掉浮点误差带来的长尾巴，比如 0.30000000000000004。 */
const trimNumber = (value: number): string => String(Number(value.toPrecision(15)));

/** 以天为单位的时长写成 时:分:秒，比如 1.0625 天是 25:30:00。 */
function duration(days: number): string {
  const seconds = Math.round(Math.abs(days) * 86_400);
  const pad = (value: number): string => String(value).padStart(2, '0');
  return `${days < 0 && seconds > 0 ? '-' : ''}${Math.floor(seconds / 3600)}:${pad(Math.floor(seconds / 60) % 60)}:${pad(seconds % 60)}`;
}

function excelDate(serial: number, format: CellFormat, date1904: boolean): string {
  if (serial < 0 || serial > 2_958_466) return trimNumber(serial);
  // Excel 误把 1900 年当闰年，1900-03-01 之前差一天
  const days = date1904 ? serial + 1462 : serial < 60 ? serial + 1 : serial;
  const iso = new Date(Math.round((days - 25_569) * 86_400) * 1000).toISOString();
  if (format === 'date') return serial % 1 === 0 ? iso.slice(0, 10) : `${iso.slice(0, 10)} ${iso.slice(11, 16)}`;
  if (format === 'time') return iso.slice(11, 19);
  return `${iso.slice(0, 10)} ${iso.slice(11, 16)}`;
}
