import PostalMime from 'postal-mime';
import { LIMITS } from '../constants.ts';
import { decodeBytes } from '../mime/charset.ts';
import { type HtmlText, htmlToText } from '../mime/html.ts';
import { officeToText } from '../mime/office.ts';
import { type PdfFailure, readPdf } from '../mime/pdf.ts';
import { oneLine, stripInvisible, tidyText } from '../mime/text.ts';
import type { AttachmentContent } from './read.ts';

export type AttachmentView =
  /** hiddenOnly：打开后看起来是空白的，text 是它藏起来的文字。 */
  | { kind: 'text'; text: string; hiddenOnly?: boolean }
  | { kind: 'image'; data: string; mimeType: string }
  | { kind: 'none'; reason: string };

const TEXT_EXTENSIONS = /\.(?:txt|csv|tsv|md|markdown|log|json|xml|ya?ml|ini|conf|ics|vcf|sql|py|js|ts|css|sh|bat|java|c|cpp|h|go|rb|php|srt|tex)$/i;
const TEXT_TYPES = /^(?:text\/|application\/(?:json|xml|x-yaml|javascript|sql|x-sh)|application\/[\w.-]+\+(?:json|xml)$)/i;

/** 把附件变成 Claude 能看的内容：文字、图片，或者说明为什么看不了。 */
export async function viewAttachment(attachment: AttachmentContent): Promise<AttachmentView> {
  const { filename, type, content, charset } = attachment;
  if (content.length === 0) return { kind: 'none', reason: '这个附件是空的。' };

  const image = imageType(content);
  if (image) {
    if (content.length > LIMITS.attachmentImageMaxBytes) return { kind: 'none', reason: `图片太大（${(content.length / 1024 / 1024).toFixed(1)} MB），没法直接显示。` };
    return { kind: 'image', data: content.toString('base64'), mimeType: image };
  }
  // 有的 PDF 开头多几个字节，所以名字或类型写明是 PDF 时往后多找一段
  const pdfAt = content.subarray(0, 1024).indexOf('%PDF-');
  if (pdfAt === 0 || (pdfAt > 0 && (type === 'application/pdf' || /\.pdf$/i.test(filename)))) return await viewPdf(content);
  if (/^PK(?:\x03\x04|\x05\x06|\x07\x08)/.test(content.subarray(0, 4).toString('latin1'))) {
    try {
      const office = officeToText(content);
      if (office) return office.text ? { kind: 'text', text: office.text } : { kind: 'none', reason: '这个文件里没有文字，可能只有图片。' };
    } catch {
      return { kind: 'none', reason: '这个文件损坏或内容太大，没法读成文字。' };
    }
    if (/\.ofd$/i.test(filename)) return { kind: 'none', reason: 'OFD 文件没法在这里读成文字。电子发票的邮件里通常还有 PDF 版，可以读那一份。' };
    return { kind: 'none', reason: '这是压缩包，没法在这里打开。' };
  }
  if (type === 'message/rfc822' || /\.eml$/i.test(filename)) return { kind: 'text', ...(await emailToText(content)) };
  if (type === 'text/html' || /\.html?$/i.test(filename)) {
    const meta = /<meta[^>]{0,200}charset\s*=\s*["']?([\w-]{2,30})/i.exec(content.subarray(0, 4096).toString('latin1'))?.[1];
    const page = htmlToText(decodeBytes(content, charset ?? meta));
    if (!page.text) return { kind: 'none', reason: '这个网页文件里没有文字。' };
    return { kind: 'text', text: withLinks(page), hiddenOnly: page.hiddenOnly };
  }
  if (TEXT_TYPES.test(type) || TEXT_EXTENSIONS.test(filename)) {
    if (!content.subarray(0, 4096).includes(0) || /utf-?16/i.test(charset ?? '') || hasUtf16Bom(content)) {
      const encoding = hasUtf16Bom(content) ? (content[0] === 0xff ? 'utf-16le' : 'utf-16be') : charset;
      return { kind: 'text', text: tidyText(stripInvisible(decodeBytes(content, encoding))) };
    }
  }
  if (/\.(?:doc|xls|ppt|wps|et|dps)$/i.test(filename)) return { kind: 'none', reason: '这是旧版 Office 或 WPS 格式，没法在这里直接读成文字。' };
  return { kind: 'none', reason: `这种文件（${oneLine(type)}）没法在这里直接读成文字。` };
}

const PDF_FAILURES: Record<PdfFailure, string> = {
  password: '这个 PDF 要密码才能打开。',
  broken: '这个 PDF 损坏了，打不开。',
  slow: '这个 PDF 太复杂，没能读出文字。',
};

async function viewPdf(content: Buffer): Promise<AttachmentView> {
  const result = await readPdf(content);
  if (typeof result === 'string') return { kind: 'none', reason: PDF_FAILURES[result] };
  const pages = result.pages.map((page) => (page === null ? null : tidyText(stripInvisible(page))));
  if (!pages.some(Boolean)) return { kind: 'none', reason: pages.includes(null) ? PDF_FAILURES.broken : '这个 PDF 里没有文字，多半是扫描件或图片。' };
  const text = pages.map((page, index) => `【第 ${index + 1} 页】\n${page || (page === null ? '（这一页读不出来）' : '（这一页没有文字，可能是图片）')}`).join('\n\n');
  return { kind: 'text', text: result.total > pages.length ? `${text}\n\n（文件太长或太复杂，只读到第 ${pages.length} 页，共 ${result.total} 页）` : text };
}

const withLinks = ({ text, links }: HtmlText): string => [text, ...links.map((link, index) => `[链接${index + 1}] ${link.url}`)].join('\n');

const hasUtf16Bom = (bytes: Buffer): boolean => (bytes[0] === 0xff && bytes[1] === 0xfe) || (bytes[0] === 0xfe && bytes[1] === 0xff);

/** 按文件内容判断，不相信文件名。 */
function imageType(bytes: Buffer): string | null {
  const head = bytes.subarray(0, 12).toString('latin1');
  if (head.startsWith('\x89PNG\r\n\x1a\n')) return 'image/png';
  if (head.startsWith('\xff\xd8\xff')) return 'image/jpeg';
  if (head.startsWith('GIF87a') || head.startsWith('GIF89a')) return 'image/gif';
  if (head.startsWith('RIFF') && head.slice(8) === 'WEBP') return 'image/webp';
  return null;
}

async function emailToText(content: Buffer): Promise<{ text: string; hiddenOnly: boolean }> {
  const parsed = await PostalMime.parse(content, { maxNestingDepth: 50, maxRfc822NestingDepth: 3 });
  const people = (list: { name?: string; address?: string }[] | undefined): string => (list ?? []).slice(0, 30).map((item) => oneLine(item.name ? `${item.name} <${item.address ?? ''}>` : (item.address ?? ''))).join('、');
  const html = parsed.html ? htmlToText(parsed.html) : null;
  const plain = tidyText(stripInvisible(parsed.text ?? ''));
  const useHtml = html !== null && html.text !== '' && (!html.hiddenOnly || !plain);
  const rows = [
    ['主题', oneLine(parsed.subject ?? '')],
    ['发件人', people(parsed.from ? [parsed.from] : [])],
    ['收件人', people(parsed.to)],
    ['抄送', people(parsed.cc)],
    ['时间', oneLine(parsed.date ?? '')],
    ['附件', parsed.attachments.map((item) => oneLine(item.filename ?? '未命名附件')).join('、')],
  ].filter(([, value]) => value);
  return { text: `${rows.map(([key, value]) => `${key}：${value}`).join('\n')}\n\n${useHtml ? withLinks(html) : plain || '（没有正文）'}`, hiddenOnly: useHtml && html.hiddenOnly };
}
