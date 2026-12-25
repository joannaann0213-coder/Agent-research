import { stripInvisible, tidyText, trimChars } from './text.ts';

/**
 * 把 HTML 邮件变成适合阅读的纯文字。
 *
 * 邮件是陌生人写的，所以这里只做一遍从头到尾的扫描：不执行任何东西、不加载外部资源，
 * 恶意构造的内容也不会让它变慢。网页上看不见的文字（display:none、字号为 0 等）会略过，
 * 让 Claude 看到的和人看到的一致。
 */

export interface HtmlLink {
  /** 正文里用 [链接n] 标注，n 从 1 开始，对应 links 的顺序。 */
  url: string;
  text: string;
}

export interface HtmlText {
  text: string;
  links: HtmlLink[];
  /** 整封信没有可见文字，text 里是隐藏文字。 */
  hiddenOnly: boolean;
}

const MAX_LINKS = 200;
const MAX_STACK = 3000;
const MAX_LOOKBACK = 300;
const MAX_ROW_LINES = 64;
const MAX_ROW_CHARS = 600;

const set = (names: string): Set<string> => new Set(names.split(' '));

const VOID = set('area base basefont bgsound br col embed frame hr img input keygen link meta param source track wbr');
const SKIP_RAW = set('script style title iframe noembed noframes');
const SKIP_TREE = set('template datalist object applet audio video canvas map');
const BLOCK = set(
  'address article aside blockquote body caption center dd details dialog dir div dl dt fieldset figcaption figure footer form ' +
    'h1 h2 h3 h4 h5 h6 header hr html includetail legend li listing main menu nav ol optgroup option p plaintext pre section summary table tbody tfoot thead tr td th ul xmp',
);
/** 前后空一行的块。 */
const PARAGRAPH = set('p h1 h2 h3 h4 h5 h6 blockquote pre ul ol dl table');
const LIST = set('ul ol menu dir');
const TABLE_SCOPE = set('table caption td th');
const TABLE_PARTS = set('table tbody thead tfoot tr td th');
const PREFORMATTED = set('pre xmp listing plaintext');
const STRUCK = set('del s strike');
const BLOCK_DISPLAY = set('block flex grid table table-row list-item flow-root');

interface OpenElement {
  name: string;
  /** 整块不显示，里面写什么样式都看不见。 */
  hidden: boolean;
  /** 字号为 0：文字看不见，但里面的元素可以重新设字号。 */
  tiny: boolean;
  /** visibility:hidden，里面的元素也可以重新设成看得见。 */
  unseen: boolean;
  pre: boolean;
  gap: 0 | 1 | 2;
  link: OpenLink | null;
  strike: OpenStrike | null;
  row: OpenRow | null;
  list: { ordered: boolean; index: number } | null;
  quote: boolean;
}

interface OpenLink {
  url: string;
  text: string;
  line: number;
}

/** 划掉的文字，写成 ~~旧价~~，不然会和旁边的新价连在一起。 */
interface OpenStrike {
  /** 是哪个标签划掉的。 */
  name: string;
  started: boolean;
  line: number;
}

interface OpenRow {
  start: number;
  cells: number[];
}

interface Line {
  quote: number;
  text: string;
}

export function htmlToText(html: string): HtmlText {
  const visible = new Converter(html, false).run();
  if (visible.hasContent || !visible.skippedHidden) return { text: visible.hasContent ? visible.text : '', links: visible.links, hiddenOnly: false };
  const everything = new Converter(html, true).run();
  return { text: everything.text, links: everything.links, hiddenOnly: everything.text !== '' };
}

class Converter {
  private readonly html: string;
  private readonly showHidden: boolean;
  private readonly stack: OpenElement[] = [];
  private readonly lines: Line[] = [];
  private readonly links: HtmlLink[] = [];
  private readonly linkNumbers = new Map<string, number>();
  private current = '';
  private space = false;
  private wantBlank = false;
  private quoteDepth = 0;
  private skippedHidden = false;
  /** 有没有写过文字或图片。只有横线的不算有内容。 */
  private hasContent = false;
  /** 列表符号，等这一项真的有内容时才写。 */
  private marker = '';
  private held: Pick<OpenElement, 'link' | 'strike'> = { link: null, strike: null };
  /** 上标、下标：before 刚开始，raised 已写成 ^2，lowered 是下标刚结束，after 是上标刚结束。 */
  private script: 'none' | 'before' | 'raised' | 'after' | 'lowered' = 'none';

  constructor(html: string, showHidden: boolean) {
    this.html = html;
    this.showHidden = showHidden;
  }

  run(): { text: string; links: HtmlLink[]; skippedHidden: boolean; hasContent: boolean } {
    this.scan();
    while (this.stack.length > 0) this.closeTop();
    this.endLine();
    const text = this.lines
      .map((line) => (line.quote > 0 ? `${'> '.repeat(Math.min(line.quote, 3))}${line.text}` : line.text))
      .join('\n');
    return { text: tidyText(text), links: this.links, skippedHidden: this.skippedHidden, hasContent: this.hasContent };
  }

  private scan(): void {
    const { html } = this;
    let i = 0;
    while (i < html.length) {
      const lt = html.indexOf('<', i);
      if (lt === -1) {
        this.text(html.slice(i));
        return;
      }
      if (lt > i) this.text(html.slice(i, lt));

      if (html.startsWith('<!--', lt)) {
        i = commentEnd(html, lt);
        if (i === -1) return;
        continue;
      }
      const next = html.charCodeAt(lt + 1);
      if (next === 0x21 /* ! */ || next === 0x3f /* ? */) {
        const end = html.indexOf('>', lt);
        if (end === -1) return;
        i = end + 1;
        continue;
      }
      const closing = next === 0x2f; /* / */
      const nameStart = lt + (closing ? 2 : 1);
      if (!isLetter(html.charCodeAt(nameStart))) {
        // 正文里单独的「<」，比如「金额 < 100」
        this.text('<');
        i = lt + 1;
        continue;
      }
      let nameEnd = nameStart;
      while (nameEnd < html.length && !isNameEnd(html.charCodeAt(nameEnd))) nameEnd++;
      const name = nameEnd - nameStart > 40 ? 'unknown' : html.slice(nameStart, nameEnd).toLowerCase();
      const end = findTagEnd(html, nameEnd);
      if (end === -1) return; // 标签没写完：正文在这里被截断

      if (closing) {
        this.closeTag(name);
        i = end + 1;
        continue;
      }
      if (SKIP_RAW.has(name)) {
        const close = new RegExp(`</${name}[\\s/>]`, 'gi');
        close.lastIndex = end + 1;
        const match = close.exec(html);
        if (!match) return;
        const closeEnd = html.indexOf('>', match.index);
        if (closeEnd === -1) return;
        i = closeEnd + 1;
        continue;
      }
      this.openTag(name, end > nameEnd ? parseAttributes(html.slice(nameEnd, end)) : NO_ATTRIBUTES);
      i = end + 1;
    }
  }

  private get top(): OpenElement | undefined {
    return this.stack[this.stack.length - 1];
  }

  private openTag(name: string, attributes: Map<string, string>): void {
    if (BLOCK.has(name)) this.closeParagraph();
    if (name === 'li') this.closeImplied(['li'], (open) => LIST.has(open) || TABLE_SCOPE.has(open));
    else if (name === 'dt' || name === 'dd') this.closeImplied(['dt', 'dd'], (open) => open === 'dl' || TABLE_SCOPE.has(open));
    else if (name === 'td' || name === 'th') this.closeImplied(['td', 'th'], (open) => open === 'tr' || open === 'table');
    else if (name === 'tr') this.closeImplied(['tr'], (open) => open === 'table');
    else if (name === 'a') this.closeImplied(['a'], (open) => TABLE_SCOPE.has(open));

    const parent = this.top;
    const style = parseStyle(attributes.get('style'));
    const visibility = style.get('visibility');
    const hidden = (parent?.hidden ?? false) || attributes.has('hidden') || isHiddenStyle(name, style) || SKIP_TREE.has(name);
    const tiny = fontIsInvisible(style) ?? parent?.tiny ?? false;
    const unseen = visibility === undefined || visibility === 'inherit' ? (parent?.unseen ?? false) : visibility === 'hidden' || visibility === 'collapse';

    if (VOID.has(name)) {
      if (!this.canShow(hidden)) return;
      if (name === 'br') this.endLine(true);
      else if (name === 'hr' && this.canShow(unseen)) {
        this.endLine();
        this.lines.push({ quote: this.quoteDepth, text: '----------' });
      } else if (name === 'img' && this.canShow(unseen)) this.image(attributes);
      return;
    }

    if (this.stack.length >= MAX_STACK) return;

    const isBlock = BLOCK.has(name) || BLOCK_DISPLAY.has(style.get('display') ?? '');
    const gap: 0 | 1 | 2 = !isBlock ? 0 : PARAGRAPH.has(name) && !hasZeroMargin(style) && !this.insideList(name) ? 2 : 1;
    if (gap !== 0 && this.canShow(hidden)) this.block(gap);

    const struck = STRUCK.has(name) || /line-through/.test(`${style.get('text-decoration') ?? ''} ${style.get('text-decoration-line') ?? ''}`);
    const element: OpenElement = {
      name,
      hidden,
      tiny,
      unseen,
      pre: PREFORMATTED.has(name) || (parent?.pre ?? false) || /^(?:pre|break-spaces)/.test(style.get('white-space') ?? ''),
      gap,
      link: parent?.link ?? null,
      strike: parent?.strike ?? (struck ? { name, started: false, line: this.lines.length } : null),
      row: null,
      list: null,
      quote: false,
    };
    this.stack.push(element);
    if (!this.canShow(hidden)) return;

    if (name === 'a') {
      const url = safeUrl(attributes.get('href'));
      element.link = url ? { url, text: '', line: this.lines.length } : null;
    } else if (name === 'blockquote') {
      element.quote = true;
      this.quoteDepth++;
    } else if (LIST.has(name)) {
      element.list = { ordered: name === 'ol', index: Number(attributes.get('start')) || 1 };
    } else if (name === 'li') {
      this.bullet();
    } else if (name === 'tr') {
      this.flushBlank();
      element.row = { start: this.lines.length, cells: [] };
    } else if (name === 'td' || name === 'th') {
      this.nearestRow()?.cells.push(this.lines.length);
    } else if (name === 'sup') {
      this.script = 'before';
    }
  }

  private closeTag(name: string): void {
    if (name === 'br') {
      this.endLine(true);
      return;
    }
    const scoped = !TABLE_SCOPE.has(name) && !['tr', 'tbody', 'thead', 'tfoot'].includes(name);
    const floor = Math.max(0, this.stack.length - MAX_LOOKBACK);
    for (let i = this.stack.length - 1; i >= floor; i--) {
      const open = this.stack[i]!.name;
      if (open === name) {
        while (this.stack.length > i) this.closeTop();
        return;
      }
      if (scoped ? TABLE_SCOPE.has(open) : open === 'table') return;
    }
  }

  /** 块元素会让还开着的 <p> 自动结束；如果当时正在链接或划掉的文字里面，要接着算数。 */
  private closeParagraph(): void {
    const { link, strike } = this.top ?? { link: null, strike: null };
    // <p> 自己带的划线样式到它结束为止
    this.held = { link, strike: strike?.name === 'p' ? null : strike };
    this.closeImplied(['p'], (open) => open !== 'p' && BLOCK.has(open));
    const { held } = this;
    this.held = { link: null, strike: null };
    if (held.link && held.link !== this.top?.link) this.reopen('a', { link: held.link });
    if (held.strike && held.strike !== this.top?.strike) this.reopen(held.strike.name, { strike: held.strike });
  }

  private reopen(name: string, carry: Partial<Pick<OpenElement, 'link' | 'strike'>>): void {
    const { hidden = false, tiny = false, unseen = false, pre = false, link = null, strike = null } = this.top ?? {};
    this.stack.push({ name, hidden, tiny, unseen, pre, gap: 0, link, strike, row: null, list: null, quote: false, ...carry });
  }

  /** HTML 允许省略的结束标签：新开一个 <li> 时，上一个 <li> 自动结束，等等。 */
  private closeImplied(targets: string[], isBoundary: (name: string) => boolean): void {
    const floor = Math.max(0, this.stack.length - MAX_LOOKBACK);
    for (let i = this.stack.length - 1; i >= floor; i--) {
      const open = this.stack[i]!.name;
      if (targets.includes(open)) {
        while (this.stack.length > i) this.closeTop();
        return;
      }
      if (isBoundary(open)) return;
    }
  }

  private closeTop(): void {
    const element = this.stack.pop();
    if (!element) return;
    if (element.link && element.link !== this.top?.link && element.link !== this.held.link) this.finishLink(element.link);
    if (element.strike?.started && element.strike !== this.top?.strike && element.strike !== this.held.strike) this.mark('~~', element.strike.line);
    if (element.name === 'sup') this.script = this.script === 'raised' ? 'after' : 'none';
    else if (element.name === 'sub') this.script = 'lowered';
    else if (element.name === 'li') this.marker = '';
    if (element.gap !== 0 && this.canShow(element.hidden)) this.block(element.gap);
    if (element.row) this.finishRow(element.row);
    if (element.quote) this.quoteDepth--;
  }

  private canShow(hidden: boolean): boolean {
    return this.showHidden || !hidden;
  }

  private insideList(name: string): boolean {
    if (!LIST.has(name)) return false;
    const floor = Math.max(0, this.stack.length - MAX_LOOKBACK);
    for (let i = this.stack.length - 1; i >= floor; i--) if (this.stack[i]!.list) return true;
    return false;
  }

  private nearestRow(): OpenRow | null {
    const floor = Math.max(0, this.stack.length - 8);
    for (let i = this.stack.length - 1; i >= floor; i--) {
      const element = this.stack[i]!;
      if (element.row) return element.row;
      if (element.name === 'table') return null;
    }
    return null;
  }

  private text(raw: string): void {
    const top = this.top;
    if (top && !this.canShow(top.hidden || top.tiny || top.unseen)) {
      if (!this.skippedHidden && raw.trim()) this.skippedHidden = true;
      return;
    }
    const decoded = stripInvisible(raw.includes('&') ? decodeEntities(raw) : raw);
    if (top?.pre) {
      const parts = decoded.replace(/\r\n?/g, '\n').split('\n');
      parts.forEach((part, index) => {
        if (index > 0) this.endLine(true);
        if (part) this.append(part.replace(/\t/g, '    '), top.link, top.strike);
      });
      return;
    }
    const collapsed = decoded.replace(/[ \t\r\n\f\u00a0]+/g, ' ');
    const trimmed = collapsed.trim();
    if (!trimmed) {
      if (collapsed) this.space = true;
      return;
    }
    if (collapsed.startsWith(' ')) this.space = true;
    this.append(trimmed, top?.link ?? null, top?.strike ?? null);
    this.space = collapsed.endsWith(' ');
  }

  private append(value: string, link: OpenLink | null, strike: OpenStrike | null = null): void {
    this.hasContent = true;
    if (!this.current) {
      this.flushBlank();
      this.current = this.marker;
      this.marker = '';
    } else if (this.space) {
      this.current += ' ';
    } else {
      this.current += this.scriptMark(value);
    }
    if (this.script !== 'raised') this.script = 'none';
    if (strike && !strike.started) {
      strike.started = true;
      strike.line = this.lines.length;
      this.current += '~~';
    }
    if (link && link.text.length < 300) link.text += (this.space && link.text ? ' ' : '') + value;
    this.space = false;
    this.current += value;
  }

  /** 10² 的 2 是上标，直接连着写会变成 102，所以写成 10^2；后面紧跟着字母数字时再空一格。 */
  private scriptMark(value: string): string {
    if (this.script === 'before' && /[\p{L}\p{N})）]$/u.test(this.current) && /^[\d+\-−]/.test(value)) {
      this.script = 'raised';
      return '^';
    }
    if (this.script === 'after' && /^[\dA-Za-z]/.test(value)) return ' ';
    return this.script === 'lowered' && /\d$/.test(this.current) && /^\d/.test(value) ? ' ' : '';
  }

  /** forced：<br> 换行，空行也要保留；否则只在这一行有内容时换行。 */
  private endLine(forced = false): void {
    if (this.current || forced) this.lines.push({ quote: this.quoteDepth, text: this.current.trimEnd() });
    this.current = '';
    this.space = false;
  }

  private block(gap: 1 | 2): void {
    this.endLine();
    if (gap === 2) this.wantBlank = true;
  }

  private flushBlank(): void {
    const previous = this.lines[this.lines.length - 1];
    if (this.wantBlank && previous?.text) this.lines.push({ quote: Math.min(previous.quote, this.quoteDepth), text: '' });
    this.wantBlank = false;
  }

  private bullet(): void {
    let depth = 0;
    let nearest: OpenElement['list'] = null;
    const floor = Math.max(0, this.stack.length - MAX_LOOKBACK);
    for (let i = this.stack.length - 1; i >= floor; i--) {
      const list = this.stack[i]!.list;
      if (!list) continue;
      nearest ??= list;
      depth++;
    }
    const marker = nearest?.ordered ? `${nearest.index++}. ` : '- ';
    this.marker = `${'  '.repeat(Math.min(Math.max(depth - 1, 0), 6))}${marker}`;
  }

  private image(attributes: Map<string, string>): void {
    const width = Number.parseInt(attributes.get('width') ?? '', 10);
    const height = Number.parseInt(attributes.get('height') ?? '', 10);
    if (width <= 2 || height <= 2) return; // 追踪用的一像素图
    const top = this.top;
    const alt = stripInvisible(attributes.get('alt') ?? '').replace(/\s+/g, ' ').trim().slice(0, 200);
    if (alt) this.append(`[图片：${alt}]`, top?.link ?? null);
    else if (/^cid:/i.test(attributes.get('src') ?? '')) this.append('[图片]', top?.link ?? null);
  }

  private finishLink(link: OpenLink): void {
    const label = link.text.replace(/\s+/g, ' ').trim();
    if (!label || sameUrl(label, link.url)) return;
    let number = this.linkNumbers.get(link.url);
    if (number === undefined) {
      if (this.links.length >= MAX_LINKS) return;
      this.links.push({ url: link.url, text: label.slice(0, 120) });
      number = this.links.length;
      this.linkNumbers.set(link.url, number);
    }
    this.mark(` [链接${number}]`, link.line);
  }

  /** 在刚写完的文字后面加标注。里面包着块元素时（按钮常见写法），补到它最后一行后面。 */
  private mark(mark: string, firstLine: number): void {
    if (this.current) {
      this.current += mark;
      return;
    }
    for (let i = this.lines.length - 1; i >= Math.max(firstLine, this.lines.length - 20); i--) {
      const line = this.lines[i]!;
      if (line.text) {
        line.text += mark;
        return;
      }
    }
  }

  /** 每格只有一行的表格行合并成「甲 | 乙 | 丙」，看起来才像一张表。 */
  private finishRow(row: OpenRow): void {
    const end = this.lines.length;
    if (row.cells.length < 2 || end - row.start > MAX_ROW_LINES) return;
    const cells: string[] = [];
    let length = 0;
    for (let i = 0; i < row.cells.length; i++) {
      const filled = this.lines.slice(row.cells[i]!, row.cells[i + 1] ?? end).filter((line) => line.text.trim());
      if (filled.length > 1) return;
      const text = filled[0]?.text.trim() ?? '';
      cells.push(text);
      length += text.length;
    }
    if (cells.filter(Boolean).length < 2 || length > MAX_ROW_CHARS) return;
    const before = this.lines.slice(row.start, row.cells[0]!);
    const quote = this.lines[row.start]?.quote ?? this.quoteDepth;
    this.lines.length = row.start;
    this.lines.push(...before, { quote, text: cells.join(' | ').trim() });
    this.wantBlank = false;
  }
}

const COMMENT_END = /--!?>/g;

/** 注释后面的位置，没有结束时返回 -1。浏览器把 <!--> 和 <!---> 当成已经结束的空注释。 */
function commentEnd(html: string, lt: number): number {
  if (html.startsWith('>', lt + 4)) return lt + 5;
  if (html.startsWith('->', lt + 4)) return lt + 6;
  COMMENT_END.lastIndex = lt + 4;
  return COMMENT_END.test(html) ? COMMENT_END.lastIndex : -1;
}

function isLetter(code: number): boolean {
  return (code >= 0x41 && code <= 0x5a) || (code >= 0x61 && code <= 0x7a);
}

function isNameEnd(code: number): boolean {
  return code === 0x3e || code === 0x2f || code === 0x20 || code === 0x0a || code === 0x0d || code === 0x09 || code === 0x0c;
}

/** 找到标签结束的「>」，跳过属性值引号里的「>」。 */
function findTagEnd(html: string, from: number): number {
  let afterEquals = false;
  for (let i = from; i < html.length; i++) {
    const code = html.charCodeAt(i);
    if (code === 0x3e /* > */) return i;
    if (afterEquals && (code === 0x22 || code === 0x27)) {
      const close = html.indexOf(code === 0x22 ? '"' : "'", i + 1);
      if (close === -1) return html.indexOf('>', i);
      i = close;
      afterEquals = false;
      continue;
    }
    if (code === 0x3d /* = */) afterEquals = true;
    else if (code !== 0x20 && code !== 0x0a && code !== 0x0d && code !== 0x09) afterEquals = false;
  }
  return -1;
}

const NO_ATTRIBUTES: Map<string, string> = new Map();
const ATTRIBUTE = /([^\s=>"'/]+)(?:\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'>]+)))?/g;

function parseAttributes(source: string): Map<string, string> {
  const attributes = new Map<string, string>();
  let count = 0;
  for (const match of source.matchAll(ATTRIBUTE)) {
    if (++count > 100) break;
    const name = match[1]!.toLowerCase();
    if (attributes.has(name)) continue;
    const value = match[2] ?? match[3] ?? match[4] ?? '';
    attributes.set(name, value.includes('&') ? decodeEntities(value, true) : value);
  }
  return attributes;
}

type Style = Map<string, string>;
const NO_STYLE: Style = new Map();

/** 拆开 style 属性。同一项写了两次时后面的算数，除非前面那次写了 !important。 */
function parseStyle(source: string | undefined): Style {
  if (!source) return NO_STYLE;
  const style: Style = new Map();
  const locked = new Set<string>();
  for (const part of plainCss(source).toLowerCase().split(';')) {
    const colon = part.indexOf(':');
    if (colon === -1) continue;
    const name = part.slice(0, colon).trim();
    const value = part.slice(colon + 1, colon + 300);
    const mark = /!\s{0,20}important/.exec(value);
    if (locked.has(name) && !mark) continue;
    if (mark) locked.add(name);
    style.set(name, (mark ? value.slice(0, mark.index) : value).trim());
  }
  return style;
}

const CSS_SPECIAL = /\/\*[^]*?(?:\*\/|$)|"(?:[^"\\]|\\[^])*"?|'(?:[^'\\]|\\[^])*'?|\\(?:([0-9a-f]{1,6})[ \t\r\n\f]?|([^]))/gi;

/** 处理注释、引号和转义。冒号后面夹一段注释，或者把 none 写成 n\6fne，在浏览器里照样是隐藏。 */
const plainCss = (css: string): string =>
  css.replace(CSS_SPECIAL, (whole: string, hex: string | undefined, char: string | undefined) => {
    if (whole.startsWith('/')) return ' ';
    if (hex === undefined && char === undefined) return '""';
    const code = Number.parseInt(hex ?? '0', 16);
    const decoded = char ?? (code > 0 && code <= 0x10ffff ? String.fromCodePoint(code) : '');
    return /[;:]/.test(decoded) ? '_' : decoded;
  });

/** 0、0px、.0001pt（Word 的写法）都算零。 */
const isZero = (value: string | undefined): boolean => value !== undefined && /^[\d.]{1,12}(?:[a-z]{1,4}|%)?$/.test(value) && Number.parseFloat(value) < 0.01;

function isHiddenStyle(name: string, style: Style): boolean {
  if (style.size === 0) return false;
  if (style.get('display') === 'none' || isZero(style.get('opacity'))) return true;
  // 表格会被内容撑开，宽高写 0 也看得见
  if (TABLE_PARTS.has(name) || !['overflow', 'overflow-x', 'overflow-y'].some((key) => /^(?:hidden|clip)/.test(style.get(key) ?? ''))) return false;
  return ['height', 'max-height', 'width', 'max-width'].some((key) => isZero(style.get(key)));
}

const FONT_SIZE = /^(\d{1,6}(?:\.\d{0,6})?|\.\d{1,6})(px|pt|em|rem|%)?(?:\/|$)/;

/** undefined 表示这个元素没有设字号，沿用外层的。 */
function fontIsInvisible(style: Style): boolean | undefined {
  const own = style.get('font-size');
  // font 是合写：font: bold 700 12px/1.5 宋体。没带单位的数字是粗细，只有 0 才是字号
  const value = own ?? style.get('font')?.split(/\s+/).find((part) => FONT_SIZE.exec(part)?.[2] !== undefined || /^0(?:\/|$)/.test(part));
  if (value === undefined || value === 'inherit') return undefined;
  const match = FONT_SIZE.exec(value);
  if (!match) return false;
  const size = Number(match[1]);
  const unit = match[2];
  if (unit === 'px' || unit === 'pt') return size < 2;
  if (unit === 'em' || unit === 'rem') return size < 0.1;
  if (unit === '%') return size < 10;
  return size === 0;
}

function hasZeroMargin(style: Style): boolean {
  const margin = style.get('margin')?.split(/\s+/) ?? [];
  // margin 按上、右、下、左写；只写一到两个数时，下边和上边一样
  return isZero(style.get('margin-bottom') ?? margin[2] ?? margin[0]);
}

function safeUrl(href: string | undefined): string | null {
  const url = stripInvisible(href ?? '').replace(/[\s]+/g, '');
  if (!/^(?:https?:\/\/|mailto:|tel:)/i.test(url)) return null;
  return url.length > 4000 ? null : url;
}

function sameUrl(label: string, url: string): boolean {
  const normalize = (value: string): string =>
    value
      .trim()
      .toLowerCase()
      .replace(/^(?:https?:\/\/|mailto:|tel:)/, '')
      .replace(/\/$/, '');
  return normalize(label) === normalize(url);
}

const NAMED: Record<string, string> = {
  amp: '&', lt: '<', gt: '>', quot: '"', apos: "'", nbsp: '\u00a0', iexcl: '¡', cent: '¢', pound: '£', curren: '¤', yen: '¥',
  brvbar: '¦', sect: '§', uml: '¨', copy: '©', ordf: 'ª', laquo: '«', not: '¬', shy: '', reg: '®', macr: '¯', deg: '°',
  plusmn: '±', sup1: '¹', sup2: '²', sup3: '³', acute: '´', micro: 'µ', para: '¶', middot: '·', cedil: '¸', ordm: 'º',
  raquo: '»', frac14: '¼', frac12: '½', frac34: '¾', iquest: '¿', times: '×', divide: '÷',
  agrave: 'à', aacute: 'á', acirc: 'â', atilde: 'ã', auml: 'ä', aring: 'å', aelig: 'æ', ccedil: 'ç', egrave: 'è', eacute: 'é',
  ecirc: 'ê', euml: 'ë', igrave: 'ì', iacute: 'í', icirc: 'î', iuml: 'ï', ntilde: 'ñ', ograve: 'ò', oacute: 'ó', ocirc: 'ô',
  otilde: 'õ', ouml: 'ö', oslash: 'ø', ugrave: 'ù', uacute: 'ú', ucirc: 'û', uuml: 'ü', yuml: 'ÿ', szlig: 'ß',
  Agrave: 'À', Aacute: 'Á', Acirc: 'Â', Auml: 'Ä', Aring: 'Å', AElig: 'Æ', Ccedil: 'Ç', Egrave: 'È', Eacute: 'É', Ecirc: 'Ê',
  Ntilde: 'Ñ', Oacute: 'Ó', Ouml: 'Ö', Oslash: 'Ø', Uacute: 'Ú', Uuml: 'Ü',
  ndash: '–', mdash: '—', lsquo: '‘', rsquo: '’', sbquo: '‚', ldquo: '“', rdquo: '”', bdquo: '„', dagger: '†', bull: '•',
  hellip: '…', permil: '‰', prime: '′', lsaquo: '‹', rsaquo: '›', euro: '€', trade: '™', larr: '←', uarr: '↑', rarr: '→',
  darr: '↓', harr: '↔', rArr: '⇒', infin: '∞', asymp: '≈', ne: '≠', le: '≤', ge: '≥', check: '✓', star: '☆', starf: '★',
  ensp: ' ', emsp: ' ', thinsp: ' ', zwnj: '', zwj: '\u200d', lrm: '', rlm: '', numsp: ' ', puncsp: ' ', hairsp: ' ',
  alpha: 'α', beta: 'β', gamma: 'γ', delta: 'δ', pi: 'π', omega: 'ω', Omega: 'Ω', mu: 'μ', loz: '◊', hearts: '♥',
  colon: ':', comma: ',', period: '.', excl: '!', num: '#', dollar: '$', percnt: '%', lpar: '(', rpar: ')', ast: '*', plus: '+',
  sol: '/', semi: ';', equals: '=', quest: '?', commat: '@', lsqb: '[', rsqb: ']', lbrack: '[', rbrack: ']', lowbar: '_',
  lcub: '{', rcub: '}', verbar: '|', vert: '|', Tab: '\t', NewLine: '\n', hyphen: '‐', dash: '‐',
};
/** 老写法里可以不带分号的实体。 */
const LEGACY = set('amp lt gt quot nbsp copy reg yen pound cent middot times divide deg sect para laquo raquo shy');

export function decodeEntities(text: string, inAttribute = false): string {
  return text.replace(
    /&(?:#[xX]([0-9a-fA-F]{1,8})|#([0-9]{1,10})|([A-Za-z][A-Za-z0-9]{1,31}))(;?)/g,
    (whole: string, hex: string | undefined, decimal: string | undefined, name: string | undefined, semicolon: string) => {
      if (name !== undefined) {
        if (semicolon) return Object.hasOwn(NAMED, name) ? NAMED[name]! : whole;
        if (inAttribute) return whole;
        for (const legacy of LEGACY) if (name.startsWith(legacy)) return NAMED[legacy]! + name.slice(legacy.length);
        return whole;
      }
      const code = hex !== undefined ? Number.parseInt(hex, 16) : Number(decimal);
      if (code >= 0x80 && code <= 0x9f) return new TextDecoder('windows-1252').decode(Uint8Array.of(code));
      if (code === 0 || code > 0x10ffff || (code >= 0xd800 && code <= 0xdfff)) return '\ufffd';
      return String.fromCodePoint(code);
    },
  );
}

/** 把 [链接1] 换回真正的网址。写进要发出去的邮件时用，收件人看不懂编号。 */
export function expandLinks(text: string, links: HtmlLink[]): string {
  return text.replace(/\[链接(\d+)\]/g, (whole, number: string) => {
    const link = links[Number(number) - 1];
    return link ? `(${link.url})` : whole;
  });
}

const EMBED_DROP = set('script title iframe object noscript applet');
const EMBED_UNWRAP = set('html head body meta base link embed frame frameset script iframe object noscript applet title');

/**
 * 转发时要原样保留对方的排版：取出 HTML 里的正文部分，
 * 去掉脚本、注释和整页才用得到的标签。同样只扫描一遍。
 */
export function embedHtml(html: string): string {
  const output: string[] = [];
  let i = 0;
  while (i < html.length) {
    const lt = html.indexOf('<', i);
    if (lt === -1) {
      output.push(html.slice(i));
      break;
    }
    if (lt > i) output.push(html.slice(i, lt));
    if (html.startsWith('<!--', lt)) {
      i = commentEnd(html, lt);
      if (i === -1) break;
      continue;
    }
    const next = html.charCodeAt(lt + 1);
    const nameStart = next === 0x2f ? lt + 2 : lt + 1;
    if (next !== 0x21 && next !== 0x3f && !isLetter(html.charCodeAt(nameStart))) {
      output.push('&lt;');
      i = lt + 1;
      continue;
    }
    let nameEnd = nameStart;
    while (nameEnd < html.length && !isNameEnd(html.charCodeAt(nameEnd))) nameEnd++;
    const name = html.slice(nameStart, Math.min(nameEnd, nameStart + 40)).toLowerCase();
    const end = findTagEnd(html, nameEnd);
    if (end === -1) break;
    i = end + 1;
    if (next === 0x21 || next === 0x3f) continue;
    if (nameStart === lt + 1 && (name === 'style' || EMBED_DROP.has(name))) {
      const close = new RegExp(`</${name}(?=[\\s/>])`, 'gi');
      close.lastIndex = i;
      const match = close.exec(html);
      const closeEnd = match ? html.indexOf('>', match.index) : -1;
      if (closeEnd === -1) break;
      if (name === 'style') output.push(html.slice(lt, closeEnd + 1));
      i = closeEnd + 1;
      continue;
    }
    if (!EMBED_UNWRAP.has(name)) output.push(html.slice(lt, i));
  }
  return output.join('');
}

export function escapeHtml(text: string): string {
  return text.replace(/[&<>"']/g, (char) => `&#${char.charCodeAt(0)};`);
}

/** 写信时由纯文字生成 HTML 版：保留换行和连续空格，网址变成可点的链接。 */
export function textToHtml(text: string): string {
  const lines = text.replace(/\r\n?/g, '\n').split('\n');
  return lines
    .map((line) => {
      let html = '';
      let last = 0;
      for (const match of line.matchAll(/https?:\/\/[^\s<>"'，。；：！？、）】》」』“”‘’]+/g)) {
        const url = trimChars(match[0], /[.,;:!?)\]}]/);
        html += escapeHtml(line.slice(last, match.index));
        html += `<a href="${escapeHtml(url)}">${escapeHtml(url)}</a>`;
        last = match.index + url.length;
      }
      html += escapeHtml(line.slice(last));
      return `<div>${html.replace(/^ | {2,}/g, (spaces) => '&nbsp;'.repeat(spaces.length)) || '<br>'}</div>`;
    })
    .join('\n');
}
