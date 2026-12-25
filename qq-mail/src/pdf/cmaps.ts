import { readFileSync } from 'node:fs';

/**
 * 字符对照表：很多中文 PDF 不带字体，只写字的编号，要靠它换成文字。
 * 直接运行源代码时从 pdfjs-dist 里读；打包时 scripts/build.mjs 会把这个文件换成内嵌数据的版本。
 */
export function characterMap(filename: string): Uint8Array | null {
  if (!/^[\w-]+\.bcmap$/.test(filename)) return null;
  try {
    return new Uint8Array(readFileSync(new URL(`../../node_modules/pdfjs-dist/cmaps/${filename}`, import.meta.url)));
  } catch {
    return null;
  }
}
