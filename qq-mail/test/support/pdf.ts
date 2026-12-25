import { deflateSync } from 'node:zlib';

/** [横坐标, 纵坐标, 文字, 字号]，原点在页面左下角，A4 纸是 595×842。 */
export type PdfText = [number, number, string, number?];

/** 生成最简单的 PDF。和很多电子发票一样，只写标准字体的名字，不带字体文件。一页可以是文字清单，也可以直接是绘图指令。 */
export function makePdf(pages: (PdfText[] | string)[], options: { rotate?: number; toUnicode?: string; annotations?: string[] } = {}): Buffer {
  const objects: Buffer[] = [];
  const add = (dictionary: string, stream?: Buffer): number => {
    const body = stream ? [Buffer.from(`${dictionary.replace(/>>$/, `/Length ${stream.length}>>`)}\nstream\n`), stream, Buffer.from('\nendstream')] : [Buffer.from(dictionary)];
    objects.push(Buffer.concat([Buffer.from(`${objects.length + 1} 0 obj\n`), ...body, Buffer.from('\nendobj\n')]));
    return objects.length;
  };
  const kids = pages.map((_, index) => 6 + index * 2 + (options.toUnicode ? 1 : 0));
  add('<</Type/Catalog/Pages 2 0 R>>');
  add(`<</Type/Pages/Count ${pages.length}/Kids[${kids.map((id) => `${id} 0 R`).join(' ')}]>>`);
  add(`<</Type/Font/Subtype/Type0/BaseFont/STSong-Light/Encoding/UniGB-UCS2-H/DescendantFonts[4 0 R]${options.toUnicode ? '/ToUnicode 6 0 R' : ''}>>`);
  add('<</Type/Font/Subtype/CIDFontType0/BaseFont/STSong-Light/CIDSystemInfo<</Registry(Adobe)/Ordering(GB1)/Supplement 4>>/FontDescriptor 5 0 R/DW 1000/W[1 95 500]>>');
  add('<</Type/FontDescriptor/FontName/STSong-Light/Flags 6/FontBBox[-25 -254 1000 880]/ItalicAngle 0/Ascent 880/Descent -120/CapHeight 880/StemV 93>>');
  if (options.toUnicode) add('<<>>', Buffer.from(options.toUnicode));
  for (const page of pages) {
    const commands = typeof page === 'string' ? page : page.map(([x, y, text, size = 10]) => `BT /F1 ${size} Tf ${x} ${y} Td <${Buffer.from(text, 'utf16le').swap16().toString('hex')}> Tj ET`).join('\n');
    add(`<</Type/Page/Parent 2 0 R/MediaBox[0 0 595 842]/Rotate ${options.rotate ?? 0}/Resources<</Font<</F1 3 0 R>>>>/Annots[${(options.annotations ?? []).join(' ')}]/Contents ${objects.length + 2} 0 R>>`);
    add('<</Filter/FlateDecode>>', deflateSync(Buffer.from(commands, 'latin1')));
  }
  const header = Buffer.from('%PDF-1.7\n');
  let position = header.length;
  const offsets = objects.map((object) => (position += object.length) - object.length);
  const table = offsets.map((offset) => `${String(offset).padStart(10, '0')} 00000 n \n`).join('');
  return Buffer.concat([header, ...objects, Buffer.from(`xref\n0 ${objects.length + 1}\n0000000000 65535 f \n${table}trailer\n<</Size ${objects.length + 1}/Root 1 0 R>>\nstartxref\n${position}\n%%EOF\n`)]);
}
