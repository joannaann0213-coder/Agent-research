// Print an HTML file to PDF with headless Chromium.
// usage: node print.js <in.html> <out.pdf> [--png <out.png>]
const { chromium } = require('playwright');
const path = require('path');

(async () => {
  const args = process.argv.slice(2);
  const [htmlPath, pdfPath] = args;
  const browser = await chromium.launch();
  const page = await browser.newPage();
  page.on('console', (m) => { if (m.type() === 'error') console.error('[page] ' + m.text()); });
  await page.goto('file://' + path.resolve(htmlPath), { waitUntil: 'load' });
  await page.evaluate(() => document.fonts.ready);
  await page.pdf({
    path: pdfPath, format: 'A4', printBackground: true, preferCSSPageSize: true,
    outline: true, tagged: false, margin: { top: '0', bottom: '0', left: '0', right: '0' },
  });
  await browser.close();
  console.log('printed ' + pdfPath);
})().catch((e) => { console.error(e); process.exit(1); });
