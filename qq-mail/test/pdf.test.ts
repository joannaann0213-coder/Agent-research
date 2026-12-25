import assert from 'node:assert/strict';
import { describe, it } from 'node:test';
import { type AttachmentView, viewAttachment } from '../src/mail/attachment-text.ts';
import { readPdf } from '../src/mime/pdf.ts';
import { displayWidth, layoutPage, type TextBox } from '../src/pdf/layout.ts';
import { makePdf, type PdfText } from './support/pdf.ts';

const view = (content: Buffer, filename = '文件.pdf'): Promise<AttachmentView> => viewAttachment({ id: '2', filename, type: 'application/pdf', size: content.length, content });
const textOf = async (content: Buffer): Promise<string> => {
  const result = await view(content);
  assert.equal(result.kind, 'text', JSON.stringify(result));
  return result.kind === 'text' ? result.text : '';
};

const box = (text: string, left: number, baseline: number, size = 10): TextBox => ({ text, left, right: left + (displayWidth(text) * size) / 2, baseline, size });

describe('按位置拼成一行行', () => {
  it('隔得远的垫空格，两行的同一列对齐', () => {
    const text = layoutPage([box('项目', 0, 10), box('数量', 200, 10), box('金额', 300, 10), box('纸', 0, 30), box('350', 300, 30)]);
    assert.deepEqual(text.split('\n'), [`项目${' '.repeat(36)}数量${' '.repeat(16)}金额`, `纸${' '.repeat(58)}350`]);
  });

  it('被排版拉开的汉字不加空格，画两遍的加粗只算一遍，上标跟着正文', () => {
    assert.equal(layoutPage([box('合', 0, 10), box('同', 14, 10), box('书', 28, 10)]), '合同书');
    assert.equal(layoutPage([box('发票', 0, 10), box('发票', 0.4, 10)]), '发票');
    assert.equal(layoutPage([box('面积10m', 0, 100), box('2', 35, 96, 6), box('左右', 39, 100)]), '面积10m2左右');
  });

  it('段落之间空一行，奇怪的坐标不影响其他文字', () => {
    assert.equal(layoutPage([box('甲', 0, 10), box('乙', 0, 25), box('丙', 0, 70), { ...box('坏', 0, 0), left: NaN }]), '甲\n乙\n\n丙');
    assert.equal(layoutPage([]), '');
  });
});

describe('读 PDF 附件', () => {
  it('发票先画栏目名、后画内容，也能对上', async () => {
    const labels: PdfText[] = [[60, 760, '购买方：'], [330, 760, '销售方：'], [60, 700, '项目名称'], [330, 700, '金额'], [60, 660, '价税合计']];
    const values: PdfText[] = [[100, 760, '测试公司'], [370, 760, '某某纸业'], [60, 680, '*纸制品*打印纸'], [330, 680, '¥350.00'], [330, 660, '¥350.00']];
    const lines = (await textOf(makePdf([[...labels, ...values], [[60, 780, 'Page two, English.']]]))).split('\n');
    assert.match(lines[1]!, /^购买方：测试公司 +销售方：某某纸业$/);
    assert.match(lines[3]!, /^项目名称 +金额$/);
    assert.match(lines[4]!, /^\*纸制品\*打印纸 +¥350\.00$/);
    assert.match(lines[5]!, /^价税合计 +¥350\.00$/);
    assert.deepEqual(lines.slice(6), ['', '【第 2 页】', 'Page two, English.']);
  });

  it('两栏的文章先读完左栏再读右栏', async () => {
    const column = (name: string, x: number): PdfText[] => Array.from({ length: 10 }, (_, i) => [x, 700 - i * 16, `${name}${i}这一行是排得很满的正文内容一共二十来个字`]);
    const text = await textOf(makePdf([[[200, 760, '一篇两栏的文章', 18], ...column('左', 60), ...column('右', 320), [280, 60, '第 1 页共 1 页，这是页脚说明文字']]]));
    const order = [...text.matchAll(/[左右]\d/g)].map(([found]) => found);
    assert.deepEqual(order, [...Array.from({ length: 10 }, (_, i) => `左${i}`), ...Array.from({ length: 10 }, (_, i) => `右${i}`)]);
  });

  it('横放的页面转正后再读，斜的水印放到最后', async () => {
    const sideways = 'BT /F1 12 Tf 0 1 -1 0 95 80 Tm <7b2c4e00884c> Tj ET BT /F1 12 Tf 0 1 -1 0 115 80 Tm <7b2c4e8c884c> Tj ET BT /F1 30 Tf 1 0 0 1 300 300 Tm <6c345370> Tj ET';
    assert.equal(await textOf(makePdf([sideways], { rotate: 90 })), '【第 1 页】\n第一行\n第二行\n\n水印');
  });

  it('把部首符号换回普通汉字', async () => {
    const toUnicode = '/CIDInit /ProcSet findresource begin 12 dict begin begincmap 1 begincodespacerange <0000> <ffff> endcodespacerange 2 beginbfchar <4e00> <2f00> <65e5> <2f47> endbfchar endcmap end end';
    assert.equal(await textOf(makePdf([[[60, 700, '一日']]], { toUnicode })), '【第 1 页】\n一日');
  });

  it('填好的表单：勾选、单选、下拉和填写的内容', async () => {
    const field = (x: number, y: number, more: string): string => `<</Type/Annot/Subtype/Widget/Rect[${x} ${y} ${x + 12} ${y + 12}]${more}>>`;
    const choice = (x: number, value: string, group: string): string => field(x, 698, `/Parent<</FT/Btn/Ff 32768/T(g)${group}>>/AP<</N<</${value}<<>>/Off<<>>>>>>`);
    const annotations = [
      choice(60, 'Yes', '/V/No'), choice(160, 'No', '/V/No'),
      field(60, 668, '/FT/Btn/T(a)/V/On/AS/On/AP<</N<</On<<>>/Off<<>>>>>>'), field(160, 668, '/FT/Btn/T(b)/V/Off/AS/Off/AP<</N<</On<<>>/Off<<>>>>>>'),
      field(120, 638, '/FT/Ch/Ff 131072/T(c)/Opt[[(CN)(China)][(US)(America)]]/V(CN)'),
      field(120, 608, '/FT/Tx/T(d)/V(Li Si)'),
    ];
    const labels: PdfText[] = [[75, 700, '是'], [175, 700, '否'], [75, 670, '同意'], [175, 670, '订阅'], [60, 640, '国家'], [60, 610, '姓名']];
    const lines = (await textOf(makePdf([labels], { annotations }))).split('\n').slice(1).map((line) => line.replace(/ +/g, ' '));
    assert.deepEqual(lines, ['☐ 是 ☑ 否', '☑ 同意 ☐ 订阅', '国家 China', '姓名 Li Si']);
    // 扫描件上叠着勾选框，要说清楚正文没读到
    const scanned = ['0 0 100 100 re f'];
    assert.deepEqual(await view(makePdf(scanned, { annotations: annotations.slice(0, 4) })), { kind: 'none', reason: '这个 PDF 里没有文字，多半是扫描件或图片。' });
    assert.match(await textOf(makePdf(scanned, { annotations })), /^【第 1 页】\n（这一页本身是图片，读不到；下面只是后来填写的内容）\n[\s\S]*China[\s\S]*Li Si$/);
  });

  it('扫描件、加密、损坏的说明原因', async () => {
    assert.deepEqual(await view(makePdf(['0 0 100 100 re f'])), { kind: 'none', reason: '这个 PDF 里没有文字，多半是扫描件或图片。' });
    assert.equal(await textOf(makePdf(['0 0 100 100 re f', [[60, 700, '正文']]])), '【第 1 页】\n（这一页没有文字，可能是图片）\n\n【第 2 页】\n正文');
    const locked = Buffer.from('JVBERi0xLjMKJeLjz9MKMiAwIG9iago8PAovVHlwZSAvUGFnZXMKL0NvdW50IDEKL0tpZHMgWyA0IDAgUiBdCj4+CmVuZG9iagozIDAgb2JqCjw8Ci9UeXBlIC9DYXRhbG9nCi9QYWdlcyAyIDAgUgo+PgplbmRvYmoKNCAwIG9iago8PAovVHlwZSAvUGFnZQovUmVzb3VyY2VzIDw8Cj4+Ci9NZWRpYUJveCBbIDAuMCAwLjAgMTAwIDEwMCBdCi9QYXJlbnQgMiAwIFIKPj4KZW5kb2JqCjUgMCBvYmoKPDwKL1YgMQovUiAyCi9MZW5ndGggNDAKL1AgNDI5NDk2NzI5MgovRmlsdGVyIC9TdGFuZGFyZAovTyA8NmFhZDZhNzVlZDNlM2Q2ZTIwMmNiMDg5MGU5NjJiOWM2YzAxZGY0ZGJhZDE2NzU2ZmI5ZThhMmIzMGIwODBmND4KL1UgPDQ2ZTk1MzQyNTIwZjU3MzJiZDc2NWVkMGM0OGMzNzcxMTNlZGNhMTI5Mjg5ZjY2OGI1MGM0MWVjZjdiN2FjODU+Cj4+CmVuZG9iagp4cmVmCjAgNgowMDAwMDAwMDAxIDY1NTM1IGYgCjAwMDAwMDAwMDAgMDAwMDEgZiAKMDAwMDAwMDAxNSAwMDAwMCBuIAowMDAwMDAwMDc0IDAwMDAwIG4gCjAwMDAwMDAxMjMgMDAwMDAgbiAKMDAwMDAwMDIxNyAwMDAwMCBuIAp0cmFpbGVyCjw8Ci9TaXplIDYKL1Jvb3QgMyAwIFIKL0lEIFsgPDMwMzkzNTMzMzE2NjYzMzg2MTM3MzAzMTYzMzczMDYyMzc2MzM3MzIzMzMwMzAzNjM4MzUzNjMyMzYzODY0NjM+IDwzMDM5MzUzMzMxNjY2MzM4NjEzNzMwMzE2MzM3MzA2MjM3NjMzNzMyMzMzMDMwMzYzODM1MzYzMjM2Mzg2NDYzPiBdCi9FbmNyeXB0IDUgMCBSCj4+CnN0YXJ0eHJlZgo0MzEKJSVFT0YK', 'base64');
    assert.deepEqual(await view(locked), { kind: 'none', reason: '这个 PDF 要密码才能打开。' });
    assert.deepEqual(await view(Buffer.from('%PDF-1.7\n乱七八糟')), { kind: 'none', reason: '这个 PDF 损坏了，打不开。' });
  });

  it('开头多几个字节、结尾缺一截的文件尽量读', async () => {
    const good = makePdf([[[60, 700, '正文内容']]]);
    assert.equal(await textOf(Buffer.concat([Buffer.from('\r\n\r\n'), good])), '【第 1 页】\n正文内容');
    assert.equal(await textOf(good.subarray(0, good.length - 20)), '【第 1 页】\n正文内容');
    for (const cut of [40, 300, 700, 900]) await view(good.subarray(0, cut));
  });
});

describe('故意做得很复杂的 PDF', () => {
  it('到时间就停，已经读到的页照样给出，主程序不卡', async () => {
    const heavy = 'BT /F1 10 Tf 1 0 0 1 9 9 Tm <4e00> Tj ET\n'.repeat(4_000_000);
    const bytes = makePdf([[[60, 700, '第一页']], heavy, [[60, 700, '第三页']]]);
    assert.ok(bytes.length < 1_000_000);
    let ticks = 0;
    const timer = setInterval(() => ticks++, 50);
    const started = Date.now();
    const result = await readPdf(bytes, { timeMs: 1500 });
    clearInterval(timer);
    assert.deepEqual(result, { pages: ['第一页'], total: 3 });
    assert.ok(Date.now() - started < 4000);
    assert.ok(ticks > 15, `主程序只响应了 ${ticks} 次`);
  });

  it('很小的文件解出极大的内容时，内存不会一直涨', async () => {
    const bytes = makePdf([' '.repeat(400_000_000)]);
    const before = process.memoryUsage.rss();
    let peak = 0;
    const timer = setInterval(() => (peak = Math.max(peak, process.memoryUsage.rss() - before)), 50);
    const result = await readPdf(bytes, { timeMs: 8000, memoryBytes: 300_000_000 });
    clearInterval(timer);
    assert.equal(result, 'slow');
    assert.ok(peak < 900_000_000, `多用了 ${Math.round(peak / 1e6)} MB`);
  });

  it('同时读几个文件时排队，一个坏了不影响后面的', async () => {
    const files = [makePdf([[[60, 700, '甲']]]), Buffer.from('%PDF-1.4 坏的'), makePdf([[[60, 700, '乙']]])];
    assert.deepEqual(await Promise.all(files.map((file) => readPdf(file))), [{ pages: ['甲'], total: 1 }, 'broken', { pages: ['乙'], total: 1 }]);
  });
});
