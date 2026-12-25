/**
 * 把邮件里的字节还原成文字。
 *
 * 国内邮件的编码经常标错或不标：声明 gb2312 实际是 GBK、声明 us-ascii 实际是 GBK、
 * 信头直接塞 8 位字节……所以这里先信声明，明显不对时再按字节特征判断。
 */

const GB_LABELS = new Set([
  'gb2312', 'gb_2312', 'gb_2312-80', 'gb2312-80', 'csgb2312', 'gbk', 'x-gbk', 'cp936', 'ms936',
  'windows-936', '936', 'gb18030', 'gb-18030', 'euc-cn', 'chinese', 'iso-ir-58', 'csiso58gb231280',
]);

/** 这些声明基本等于「没说」，实际内容要看字节。 */
const WEAK_LABELS = new Set(['', 'us-ascii', 'ascii', 'default', 'unknown', 'unknown-8bit', 'x-unknown', '7bit', '8bit', 'binary']);
const LATIN1_LABELS = new Set(['iso-8859-1', 'iso8859-1', 'latin1', 'l1', 'windows-1252', 'cp1252']);

export function normalizeCharset(label: string | undefined): string {
  const value = (label ?? '').trim().replace(/^["']|["']$/g, '').toLowerCase().replace(/^charset=/, '');
  if (GB_LABELS.has(value)) return 'gb18030';
  if (value === 'utf8' || value === 'unicode-1-1-utf-8' || value === 'utf-8mb4') return 'utf-8';
  if (value === 'big5-hkscs' || value === 'cp950' || value === 'big-5') return 'big5';
  if (value === 'cp949' || value === 'ks_c_5601-1987') return 'euc-kr';
  if (value === 'cp932' || value === 'ms932') return 'shift_jis';
  return value;
}

function tryDecode(bytes: Uint8Array, label: string, fatal: boolean, partial: boolean): string | null {
  try {
    // partial 时用流模式解码：末尾被截断的半个字会被丢掉，而不是变成乱码。
    return new TextDecoder(label, { fatal, ignoreBOM: false }).decode(bytes, { stream: partial });
  } catch {
    return null;
  }
}

function hasHighByte(bytes: Uint8Array): boolean {
  for (const b of bytes) if (b >= 0x80) return true;
  return false;
}

/**
 * GB2312 汉字的两个字节都 ≥ 0xA1，所以高位字节会成对出现；
 * 西欧文字里的重音字母则是孤立的一个高位字节。用这个差别区分两者。
 */
function looksLikeGb(bytes: Uint8Array): boolean {
  let high = 0;
  let paired = 0;
  let run = 0;
  for (let i = 0; i <= bytes.length; i++) {
    const b = i < bytes.length ? bytes[i]! : 0;
    if (b >= 0xa1 && b <= 0xfe) {
      run++;
      continue;
    }
    if (run > 0) {
      high += run;
      if (run >= 2) paired += run - (run % 2);
      run = 0;
    }
    if (b >= 0x80) high++;
  }
  return high > 0 && paired / high >= 0.8;
}

export function decodeBytes(bytes: Uint8Array, declared?: string, options: { partial?: boolean } = {}): string {
  const partial = options.partial ?? false;
  if (bytes.length === 0) return '';
  if (!hasHighByte(bytes)) {
    const label = normalizeCharset(declared);
    // 纯 7 位字节里只有 ISO-2022 / HZ 这类转义编码需要特别处理。
    if (label.startsWith('iso-2022')) return tryDecode(bytes, label, false, partial) ?? ascii(bytes);
    if (label.startsWith('utf-16')) return tryDecode(bytes, label, false, partial) ?? ascii(bytes);
    return ascii(bytes);
  }

  const label = normalizeCharset(declared);
  const utf8 = (): string | null => tryDecode(bytes, 'utf-8', true, partial);

  if (!WEAK_LABELS.has(label) && !LATIN1_LABELS.has(label)) {
    const strict = tryDecode(bytes, label, true, partial);
    if (strict !== null) return strict;
    // 声明的编码解不开：先看是不是 UTF-8，再看是不是国标，最后带着替换符凑合显示。
    const asUtf8 = utf8();
    if (asUtf8 !== null) return asUtf8;
    if (looksLikeGb(bytes)) return tryDecode(bytes, 'gb18030', false, partial) ?? ascii(bytes);
    return tryDecode(bytes, label, false, partial) ?? tryDecode(bytes, 'utf-8', false, partial) ?? ascii(bytes);
  }

  const asUtf8 = utf8();
  if (asUtf8 !== null) return asUtf8;
  if (looksLikeGb(bytes)) return tryDecode(bytes, 'gb18030', false, partial) ?? ascii(bytes);
  if (LATIN1_LABELS.has(label)) return tryDecode(bytes, 'windows-1252', false, partial) ?? ascii(bytes);
  return tryDecode(bytes, 'gb18030', true, partial) ?? tryDecode(bytes, 'windows-1252', false, partial) ?? ascii(bytes);
}

function ascii(bytes: Uint8Array): string {
  return Buffer.from(bytes.buffer, bytes.byteOffset, bytes.byteLength).toString('latin1');
}

/** 去掉传输编码（base64 / quoted-printable），得到原始字节。 */
export function decodeTransfer(bytes: Uint8Array, encoding: string | undefined): Buffer {
  const buffer = Buffer.from(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  switch ((encoding ?? '').trim().toLowerCase()) {
    case 'base64':
      return decodeBase64(buffer);
    case 'quoted-printable':
      return decodeQuotedPrintable(buffer);
    default:
      return buffer;
  }
}

function decodeBase64(bytes: Buffer): Buffer {
  // 有的邮件把几段各自带 = 结尾的 base64 直接拼在一起；Node 遇到第一个 = 就停，所以分段解。
  const text = bytes.toString('latin1').replace(/[^A-Za-z0-9+/=]+/g, '');
  if (!/=[^=]/.test(text)) return Buffer.from(text, 'base64');
  const output = Buffer.allocUnsafe(Math.ceil((text.length * 3) / 4) + 3);
  let length = 0;
  for (let start = 0; start < text.length; ) {
    const equals = text.indexOf('=', start);
    const end = equals === -1 ? text.length : equals;
    if (end > start) length += output.write(text.slice(start, end), length, 'base64');
    start = end + 1;
  }
  return output.subarray(0, length);
}

export function decodeQuotedPrintable(bytes: Uint8Array): Buffer {
  const out = Buffer.allocUnsafe(bytes.length);
  let length = 0;
  for (let i = 0; i < bytes.length; i++) {
    const b = bytes[i]!;
    if (b !== 0x3d /* = */) {
      out[length++] = b;
      continue;
    }
    const high = hexValue(bytes[i + 1]);
    const low = hexValue(bytes[i + 2]);
    if (high >= 0 && low >= 0) {
      out[length++] = (high << 4) | low;
      i += 2;
      continue;
    }
    // 软换行：= 后面跟（可能的空格和）换行，整个去掉。
    let j = i + 1;
    while (bytes[j] === 0x20 || bytes[j] === 0x09) j++;
    if (bytes[j] === 0x0d && bytes[j + 1] === 0x0a) i = j + 1;
    else if (bytes[j] === 0x0a) i = j;
    else if (i + 2 < bytes.length) out[length++] = b; // 不合规的 =，原样保留
    // 其余情况是内容在 = 处被截断，丢掉残缺的部分
    else i = bytes.length;
  }
  return out.subarray(0, length);
}

function hexValue(b: number | undefined): number {
  if (b === undefined) return -1;
  if (b >= 0x30 && b <= 0x39) return b - 0x30;
  if (b >= 0x41 && b <= 0x46) return b - 0x37;
  if (b >= 0x61 && b <= 0x66) return b - 0x57;
  return -1;
}
