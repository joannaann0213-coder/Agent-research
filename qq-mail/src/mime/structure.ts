import type { MessageStructureObject } from 'imapflow';
import { oneLine } from './text.ts';

/** 邮件里的一个部分（正文、附件或图片），对应 IMAP 的分段号。 */
export interface PartInfo {
  part: string;
  type: string;
  charset?: string;
  encoding: string;
  /** 传输编码后的字节数；base64 的实际大小约为它的 3/4。 */
  size: number;
  filename: string;
  contentId?: string;
  flowed: boolean;
  delSp: boolean;
}

/** 一段正文。多数邮件只有一段，同时带纯文字版和网页版。 */
export interface BodySection {
  plain?: PartInfo;
  html?: PartInfo;
}

export interface MessageLayout {
  sections: BodySection[];
  attachments: PartInfo[];
  /** 正文里显示的图片（签名、表情、截图），不算附件。 */
  inlineImages: PartInfo[];
}

interface Leaf {
  info: PartInfo;
  disposition: string;
  named: boolean;
}

const MAX_PARTS = 500;

/** 一封信至少有一段正文或一个附件；什么都没有，说明服务器没给出可用的结构信息。 */
export const isEmptyLayout = (layout: MessageLayout): boolean => layout.sections.length + layout.attachments.length + layout.inlineImages.length === 0;

/**
 * 一个部分都没有的 multipart。163 会这样写：("mixed" NIL NIL NIL)，邮件库读成类型是「mixed/」的一个部分，
 * 照着显示就是一个不存在的附件。
 */
const isHollow = (node: MessageStructureObject): boolean => /^(?!(?:text|image|audio|video|application|message|font|model)\/)[^/]+\/$/.test(node.type);

export function describeLayout(root: MessageStructureObject | undefined): MessageLayout {
  const layout: MessageLayout = { sections: [], attachments: [], inlineImages: [] };
  if (!root || isHollow(root)) return layout;
  const fallback: Leaf[] = [];
  let budget = MAX_PARTS;

  const place = (leaf: Leaf, insideRelated: boolean): void => {
    const { info, disposition } = leaf;
    const isImage = info.type.startsWith('image/');
    if (isImage && disposition !== 'attachment' && (info.contentId || insideRelated)) layout.inlineImages.push(info);
    else {
      layout.attachments.push(info);
      if (isBodyType(info.type) && disposition !== 'attachment') fallback.push(leaf);
    }
  };

  const isBody = (leaf: Leaf): boolean => isBodyType(leaf.info.type) && leaf.disposition !== 'attachment' && !leaf.named;

  const walk = (node: MessageStructureObject): BodySection[] => {
    if (budget-- <= 0) return [];
    const children = node.type.startsWith('multipart/') ? (node.childNodes ?? []).filter((child) => !isHollow(child)) : null;
    if (!children) {
      const leaf = toLeaf(node);
      if (!isBody(leaf)) {
        place(leaf, false);
        return [];
      }
      return [leaf.info.type === 'text/html' ? { html: leaf.info } : { plain: leaf.info }];
    }

    if (node.type === 'multipart/alternative') {
      const merged: BodySection = {};
      const extra: BodySection[] = [];
      for (const child of children) {
        for (const [index, section] of walk(child).entries()) {
          if (index > 0) extra.push(section);
          else {
            merged.plain ??= section.plain;
            // 多个网页版时，后面的更完整
            if (section.html) merged.html = section.html;
          }
        }
      }
      return merged.plain || merged.html ? [merged, ...extra] : extra;
    }

    if (node.type === 'multipart/related') {
      const sections: BodySection[] = [];
      for (const [index, child] of children.entries()) {
        if (index === 0 || child.type.startsWith('multipart/')) sections.push(...walk(child));
        else if (budget-- > 0) place(toLeaf(child), true);
      }
      return sections;
    }

    return children.flatMap(walk);
  };

  layout.sections = walk(root);
  if (layout.sections.length === 0 && fallback.length > 0) {
    // 有的程序会给正文也起个文件名；找不到别的正文时就用它。
    const { info } = fallback[0]!;
    layout.sections = [info.type === 'text/html' ? { html: info } : { plain: info }];
    layout.attachments = layout.attachments.filter((item) => item !== info);
  }
  return layout;
}

function isBodyType(type: string): boolean {
  return type === 'text/plain' || type === 'text/html' || type === 'text/' || type === 'text/enriched';
}

function toLeaf(node: MessageStructureObject): Leaf {
  const type = node.type || 'application/octet-stream';
  const name = oneLine(node.dispositionParameters?.filename || node.parameters?.name || '');
  const contentId = node.id?.replace(/^<|>$/g, '').trim();
  return {
    disposition: node.disposition ?? '',
    named: name !== '',
    info: {
      // 整封信只有一个部分时，IMAP 用 1 指代它
      part: node.part ?? '1',
      type,
      charset: node.parameters?.charset,
      encoding: node.encoding ?? '',
      size: node.size ?? 0,
      filename: name || defaultName(type, node),
      ...(contentId ? { contentId } : {}),
      flowed: node.parameters?.format?.toLowerCase() === 'flowed',
      delSp: node.parameters?.delsp?.toLowerCase() === 'yes',
    },
  };
}

function defaultName(type: string, node: MessageStructureObject): string {
  if (type === 'message/rfc822') return `${oneLine(node.envelope?.subject ?? '').slice(0, 80) || '转发的邮件'}.eml`;
  if (type === 'text/calendar') return '日程邀请.ics';
  if (type === 'text/plain') return '文本.txt';
  if (type === 'text/html') return '网页.html';
  const [kind, subtype = ''] = type.split('/');
  if (kind === 'image') return `图片.${subtype === 'jpeg' ? 'jpg' : subtype.replace(/[^a-z0-9]/g, '') || 'bin'}`;
  return '未命名附件';
}

/** 附件解码后的大约字节数。 */
export function decodedSize(part: PartInfo): number {
  // base64 每 57 字节编码成 76 个字符外加换行
  return part.encoding === 'base64' ? Math.round((part.size * 57) / 78) : part.size;
}

export function formatSize(bytes: number): string {
  if (bytes < 1024) return `${bytes} 字节`;
  if (bytes < 1024 * 1024) return `${Math.round(bytes / 1024)} KB`;
  return `${(bytes / 1024 / 1024).toFixed(1)} MB`;
}
