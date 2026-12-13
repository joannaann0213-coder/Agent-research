// Pre-render pandoc math spans with KaTeX.
// usage: node mathrender.js <katex_dir> <in.html> <out.html>
const fs = require('fs');
const path = require('path');
const [, , katexDir, inPath, outPath] = process.argv;
const katex = require(path.join(katexDir, 'dist', 'katex.js'));

const macros = {
  '\\ge': '\\geqslant', '\\le': '\\leqslant', '\\geq': '\\geqslant', '\\leq': '\\leqslant',
  '\\qd': '\\mathrel{\\text{≌}}',   // 全等 ≌ (glyph from the CJK font)
  '\\xs': '\\mathrel{\\text{∽}}',   // 相似 ∽
  '\\px': '\\mathrel{/\\mkern-5mu/}', // 平行 ∥
  '\\du': '^{\\circ}',             // 度
  '\\hu': '\\overset{\\frown}{#1}',  // 弧
  '\\Rt': '\\mathrm{Rt}\\triangle',
  '\\yy': '\\because',
  '\\sy': '\\therefore',
  '\\tri': '\\triangle',
  '\\ang': '\\angle',
  '\\blank': '\\underline{\\qquad}',
};

function unescapeHtml(s) {
  return s.replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&quot;/g, '"').replace(/&#39;/g, "'").replace(/&amp;/g, '&');
}

let html = fs.readFileSync(inPath, 'utf8');
let n = 0, errors = 0;
// Chromium may break a line between inline math and the punctuation that follows it.
// Glue CJK punctuation to the formula by moving it inside the math as \text{...};
// breaks after relations inside a long formula stay possible.
html = html.replace(/“(<span class="math inline">[^<]*<\/span>)”/g, '<span class="nb">“$1”</span>');
html = html.replace(/(<span class="math inline">)([^<]*)(<\/span>)([，。；：、！？）》」]+)/g,
  (m, a, tex, c, punct) => a + tex + '\\text{' + punct + '}' + c);
html = html.replace(/([（《「]+)(<span class="math inline">)([^<]*)(<\/span>)/g,
  (m, punct, a, tex, c) => a + '\\text{' + punct + '}' + tex + c);
html = html.replace(/<span class="math (inline|display)">([\s\S]*?)<\/span>/g, (m, kind, tex) => {
  let t = unescapeHtml(tex).trim();
  // pandoc --katex leaves the TeX bare; other writers wrap it in \( \) or \[ \]
  t = t.replace(/^\\\(([\s\S]*)\\\)$/, '$1').replace(/^\\\[([\s\S]*)\\\]$/, '$1');
  n++;
  try {
    return katex.renderToString(t, {
      displayMode: kind === 'display', throwOnError: true, macros: Object.assign({}, macros),
      strict: 'ignore', output: 'html', trust: false,
    });
  } catch (e) {
    errors++;
    console.error('KaTeX error in: ' + t + '\n   ' + e.message);
    return '<span style="color:red">[MATH ERROR: ' + tex + ']</span>';
  }
});
fs.writeFileSync(outPath, html);
console.log('math rendered: ' + n + ', errors: ' + errors);
if (errors) process.exit(3);
