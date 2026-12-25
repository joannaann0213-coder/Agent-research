// 把 assets/icon.svg 画成 PNG，并写进 src/http/icon.ts。蓝色给 QQ 邮箱，绿色给 163 邮箱。只有改了图标才需要重新运行：node scripts/icon.mjs
import { readFile, writeFile } from 'node:fs/promises';
import { createRequire } from 'node:module';

const { chromium } = createRequire(import.meta.url)('playwright');
const root = new URL('..', import.meta.url);
const blue = await readFile(new URL('assets/icon.svg', root), 'utf8');
const green = [['#1f4e9c', '#17704a'], ['#0f2c5e', '#08402a'], ['#e8eef9', '#e6f3ec'], ['#b9c8e6', '#b3d6c4'], ['#2f66c4', '#1f8f60']].reduce((svg, [from, to]) => {
  if (!svg.includes(from)) throw new Error(`图标里没有 ${from}，请一起改这张换色表`);
  return svg.replaceAll(from, to);
}, blue);

const browser = await chromium.launch();
const page = await browser.newPage({ viewport: { width: 512, height: 512 } });
const icons = {};
for (const [theme, svg] of Object.entries({ blue, green })) {
  await page.setContent(`<style>html,body{margin:0;background:transparent}svg{display:block;width:512px;height:512px}</style>${svg}`);
  icons[theme] = await page.screenshot({ omitBackground: true });
}
await browser.close();
await writeFile(new URL('assets/icon.png', root), icons.blue);
const entries = Object.entries(icons).map(([theme, png]) => `  ${theme}: Buffer.from('${png.toString('base64')}', 'base64'),\n`);
await writeFile(new URL('src/http/icon.ts', root), `// 由 scripts/icon.mjs 生成，不要手改。\nexport const ICONS = {\n${entries.join('')}};\n`);
console.log(Object.entries(icons).map(([theme, png]) => `${theme} ${png.length} 字节`).join('，'));
