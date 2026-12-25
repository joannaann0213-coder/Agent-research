// 把 assets/icon.svg 画成 PNG，并写进 src/http/icon.ts。只有改了图标才需要重新运行：node scripts/icon.mjs
import { readFile, writeFile } from 'node:fs/promises';
import { createRequire } from 'node:module';

const { chromium } = createRequire(import.meta.url)('playwright');
const root = new URL('..', import.meta.url);
const svg = await readFile(new URL('assets/icon.svg', root), 'utf8');
const browser = await chromium.launch();
const page = await browser.newPage({ viewport: { width: 512, height: 512 } });
await page.setContent(`<style>html,body{margin:0;background:transparent}svg{display:block;width:512px;height:512px}</style>${svg}`);
const png = await page.screenshot({ omitBackground: true });
await browser.close();
await writeFile(new URL('assets/icon.png', root), png);
await writeFile(new URL('src/http/icon.ts', root), `// 由 scripts/icon.mjs 生成，不要手改。\nexport const ICON_PNG = Buffer.from(\n  '${png.toString('base64')}',\n  'base64',\n);\n`);
console.log(`assets/icon.png ${png.length} 字节`);
