import { inflateRawSync } from 'node:zlib';

/** 读 ZIP 需要的最少功能：Word、Excel、PPT 文件其实都是 ZIP。只在内存里读，不往硬盘写。 */
export class ZipReader {
  private readonly bytes: Buffer;
  private readonly entries = new Map<string, { method: number; size: number; offset: number }>();
  private budget: number;

  /** maxTotal 限制解压后的总大小，防止很小的文件解出极大的内容。 */
  constructor(bytes: Buffer, maxTotal = 60_000_000) {
    this.bytes = bytes;
    this.budget = maxTotal;
    const end = this.findEnd();
    if (end === -1) throw new Error('not a zip file');
    const count = Math.min(bytes.readUInt16LE(end + 10), 10_000);
    let position = bytes.readUInt32LE(end + 16);
    for (let i = 0; i < count && position + 46 <= bytes.length; i++) {
      if (bytes.readUInt32LE(position) !== 0x02014b50) break;
      const nameLength = bytes.readUInt16LE(position + 28);
      const name = bytes.toString('utf8', position + 46, position + 46 + nameLength).replaceAll('\\', '/').replace(/^\/+/, '');
      this.entries.set(name.toLowerCase(), {
        method: bytes.readUInt16LE(position + 10),
        size: bytes.readUInt32LE(position + 20),
        offset: bytes.readUInt32LE(position + 42),
      });
      position += 46 + nameLength + bytes.readUInt16LE(position + 30) + bytes.readUInt16LE(position + 32);
    }
  }

  names(): string[] {
    return [...this.entries.keys()];
  }

  /** 读一个文件的文字内容，没有这个文件时返回空字符串。 */
  text(name: string): string {
    const entry = this.entries.get(name.toLowerCase().replace(/^\/+/, ''));
    if (!entry || entry.offset + 30 > this.bytes.length || this.bytes.readUInt32LE(entry.offset) !== 0x04034b50) return '';
    const start = entry.offset + 30 + this.bytes.readUInt16LE(entry.offset + 26) + this.bytes.readUInt16LE(entry.offset + 28);
    const data = this.bytes.subarray(start, start + entry.size);
    if (entry.method !== 0 && entry.method !== 8) return '';
    const content = entry.method === 0 ? data : inflateRawSync(data, { maxOutputLength: Math.max(1, this.budget) });
    this.budget -= content.length;
    if (this.budget <= 0) throw new Error('zip content too large');
    return content[0] === 0xff && content[1] === 0xfe ? content.toString('utf16le', 2) : content.toString('utf8');
  }

  private findEnd(): number {
    const lowest = Math.max(0, this.bytes.length - 65_557);
    for (let i = this.bytes.length - 22; i >= lowest; i--) if (this.bytes.readUInt32LE(i) === 0x06054b50) return i;
    return -1;
  }
}
