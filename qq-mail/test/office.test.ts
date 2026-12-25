import assert from 'node:assert/strict';
import { describe, it } from 'node:test';
import { deflateRawSync } from 'node:zlib';
import { createZip } from '../src/http/zip-writer.ts';
import { viewAttachment } from '../src/mail/attachment-text.ts';
import { officeToText } from '../src/mime/office.ts';
import { ZipReader } from '../src/mime/zip.ts';
import { sample } from './support/messages.ts';

const view = (filename: string, content: Buffer | string, type = 'application/octet-stream'): ReturnType<typeof viewAttachment> =>
  viewAttachment({ id: '2', filename, type, size: content.length, content: Buffer.isBuffer(content) ? content : Buffer.from(content) });

describe('Word、Excel、PPT', () => {
  it('Word：段落、换行、表格、特殊字符', () => {
    const cell = (text: string): string => `<w:tc><w:p><w:r><w:t>${text}</w:t></w:r></w:p></w:tc>`;
    const xml = `<?xml version="1.0"?><w:document><w:body><w:p><w:r><w:t>合同</w:t></w:r><w:r><w:t xml:space="preserve"> 第 1 条 &amp; 附件&#x4e00;</w:t></w:r></w:p><w:p><w:r><w:t>上</w:t><w:br/><w:t>下</w:t></w:r></w:p><w:tbl><w:tr>${cell('品名')}${cell('单价')}</w:tr><w:tr>${cell('纸')}${cell('3.5')}</w:tr></w:tbl><w:p><w:r><w:delText>删掉的</w:delText></w:r></w:p></w:body></w:document>`;
    assert.deepEqual(officeToText(createZip({ 'word/document.xml': xml })), { kind: 'docx', text: '合同 第 1 条 & 附件一\n上\n下\n品名 | 单价\n纸 | 3.5' });
  });

  it('Word：格子里再套表格，文字不丢、顺序不乱；文本框不重复', () => {
    const p = (text: string): string => `<w:p><w:r><w:t>${text}</w:t></w:r></w:p>`;
    const cell = (content: string): string => `<w:tc>${content}</w:tc>`;
    const inner = `<w:tbl><w:tr>${cell(p('电脑'))}${cell(p('2 台'))}</w:tr></w:tbl>`;
    const box = `<w:p><w:r><mc:AlternateContent><mc:Choice><w:txbxContent>${p('文本框')}</w:txbxContent></mc:Choice><mc:Fallback><w:txbxContent>${p('文本框')}</w:txbxContent></mc:Fallback></mc:AlternateContent></w:r></w:p>`;
    const xml = `<w:document><w:body><w:tbl><w:tr>${cell(p('申请人'))}${cell(p('申请理由：设备老化') + inner + p('以上属实'))}${cell(p('张三'))}</w:tr></w:tbl>${box}</w:body></w:document>`;
    assert.equal(officeToText(createZip({ 'word/document.xml': xml }))?.text, '申请人 | 申请理由：设备老化\n电脑 | 2 台\n以上属实 | 张三\n文本框');
  });

  it('Excel：超过 24 小时的累计时长', () => {
    const files = {
      'xl/workbook.xml': '<workbook><sheets><sheet name="工时" r:id="a"/></sheets></workbook>',
      'xl/styles.xml': '<styleSheet><numFmts><numFmt numFmtId="180" formatCode="[h]:mm"/><numFmt numFmtId="181" formatCode="[$-804]h:mm;@"/></numFmts><cellXfs><xf numFmtId="180"/><xf numFmtId="46"/><xf numFmtId="181"/></cellXfs></styleSheet>',
      'xl/worksheets/sheet1.xml': '<worksheet><sheetData><row><c s="0"><v>1.0625</v></c><c s="1"><v>4.1666666666666664E-2</v></c><c s="0"><v>-0.5</v></c><c s="2"><v>0.75</v></c></row></sheetData></worksheet>',
    };
    assert.equal(officeToText(createZip(files))?.text, '【工作表：工时】\n25:30:00 | 1:00:00 | -12:00:00 | 18:00:00');
  });

  it('Excel：日期、百分比、空格子、公式结果、隐藏工作表', () => {
    const files = {
      'xl/workbook.xml': '<workbook><sheets><sheet name="报价" sheetId="1" r:id="rId1"/><sheet name="底价" sheetId="2" state="hidden" r:id="rId2"/></sheets></workbook>',
      'xl/_rels/workbook.xml.rels': '<Relationships><Relationship Id="rId1" Target="worksheets/a.xml"/><Relationship Id="rId2" Target="/xl/worksheets/b.xml"/></Relationships>',
      'xl/sharedStrings.xml': '<sst><si><t>日期</t></si><si><r><t>折</t></r><r><t>扣</t></r><rPh><t>zhe</t></rPh></si><si><t>两\n行</t></si></sst>',
      'xl/styles.xml': '<styleSheet><numFmts><numFmt numFmtId="176" formatCode="yyyy&quot;年&quot;m&quot;月&quot;d&quot;日&quot;"/></numFmts><cellStyleXfs><xf numFmtId="0"/></cellStyleXfs><cellXfs><xf numFmtId="0"/><xf numFmtId="14"/><xf numFmtId="9"/><xf numFmtId="176"/><xf numFmtId="22"/></cellXfs></styleSheet>',
      'xl/worksheets/a.xml': '<worksheet><sheetData><row r="1"><c r="A1" t="s"><v>0</v></c><c r="C1" t="s"><v>1</v></c></row><row r="2"><c r="A2" s="1"><v>46380</v></c><c r="C2" s="2"><v>0.85</v></c></row><row r="3"><c r="A3" s="3"><v>46380</v></c><c r="B3" t="s"><v>2</v></c><c r="C3"><f>0.1+0.2</f><v>0.30000000000000004</v></c></row><row r="4"/><row r="5"><c r="A5" s="4"><v>46380.604166666664</v></c><c r="B5" t="b"><v>1</v></c><c r="C5" t="inlineStr"><is><t>备注</t></is></c></row></sheetData></worksheet>',
      'xl/worksheets/b.xml': '<worksheet><sheetData><row><c><v>99</v></c><c><v>100</v></c></row></sheetData></worksheet>',
    };
    assert.equal(officeToText(createZip(files))?.text, '【工作表：报价】\n日期 |  | 折扣\n2026-12-24 |  | 85%\n2026-12-24 | 两 / 行 | 0.3\n2026-12-24 14:30 | TRUE | 备注\n\n【工作表：底价（隐藏）】\n99 | 100');
  });

  it('Excel：列太多、工作表太多时说明没列全', () => {
    const cells = Array.from({ length: 230 }, (_, i) => `<c><v>${i + 1}</v></c>`).join('');
    const wide = { 'xl/workbook.xml': '<workbook><sheets><sheet name="工资" r:id="a"/></sheets></workbook>', 'xl/worksheets/sheet1.xml': `<worksheet><sheetData><row>${cells}</row></sheetData></worksheet>` };
    assert.match(officeToText(createZip(wide))?.text ?? '', / \| 199 \| 200\n（这张表有 230 列，这里只取前 200 列）$/);
    const many = { 'xl/workbook.xml': `<workbook><sheets>${'<sheet name="x" r:id="a"/>'.repeat(120)}</sheets></workbook>` };
    assert.match(officeToText(createZip(many))?.text ?? '', /（空）\n\n（共 120 张工作表，这里只取前 100 张）$/);
  });

  it('PPT：按播放顺序，不按文件名顺序', () => {
    const slide = (text: string): string => `<p:sld><p:txBody><a:p><a:r><a:t>${text}</a:t></a:r></a:p></p:txBody></p:sld>`;
    const files = {
      'ppt/presentation.xml': '<p:presentation><p:sldIdLst><p:sldId id="256" r:id="rId3"/><p:sldId id="257" r:id="rId2"/></p:sldIdLst></p:presentation>',
      'ppt/_rels/presentation.xml.rels': '<Relationships><Relationship Id="rId2" Target="slides/slide1.xml"/><Relationship Id="rId3" Target="slides/slide2.xml"/></Relationships>',
      'ppt/slides/slide1.xml': slide('后放的'),
      'ppt/slides/slide2.xml': slide('先放的'),
    };
    assert.equal(officeToText(createZip(files))?.text, '【第 1 页】\n先放的\n\n【第 2 页】\n后放的');
  });
});

describe('有问题的文件', () => {
  it('很小的文件解出极大的内容时停下', async () => {
    const bomb = createZip({ 'word/document.xml': `<w:document>${' '.repeat(70_000_000)}</w:document>` });
    assert.ok(bomb.length < 200_000);
    const started = Date.now();
    assert.deepEqual(await view('x.docx', bomb), { kind: 'none', reason: '这个文件损坏或内容太大，没法读成文字。' });
    assert.ok(Date.now() - started < 3000);
  });

  it('损坏、截断、乱改过的文件不会让程序崩溃', async () => {
    const good = createZip({ 'word/document.xml': `<w:document><w:p><w:t>${'正文'.repeat(500)}</w:t></w:p></w:document>`, 'a.txt': 'x' });
    for (let i = 0; i < good.length; i += 3) {
      const broken = Buffer.from(good);
      broken[i] = broken[i]! ^ 0xff;
      await view('x.docx', broken);
      await view('x.docx', good.subarray(0, i + 1));
    }
  });

  it('大表格不会卡很久', () => {
    const row = `<row>${'<c r="A1" s="0"><v>1</v></c>'.repeat(400_000)}</row>`;
    const started = Date.now();
    officeToText(createZip({ 'xl/workbook.xml': '<workbook><sheets><sheet name="x" r:id="a"/></sheets></workbook>', 'xl/worksheets/sheet1.xml': `<worksheet><sheetData>${row}</sheetData></worksheet>` }));
    assert.ok(Date.now() - started < 3000, `用了 ${Date.now() - started} 毫秒`);
  });

  it('只存储不压缩的 ZIP 也能读', () => {
    const zip = createZip({ 'a.txt': '内容' });
    assert.equal(new ZipReader(zip).text('a.txt'), '内容');
    assert.throws(() => new ZipReader(deflateRawSync(Buffer.from('x'))));
  });
});

describe('其他附件', () => {
  it('文字、网页、邮件文件能读', async () => {
    assert.deepEqual(await view('名单.csv', Buffer.from([0xd0, 0xd5, 0xc3, 0xfb, 0x2c, 0xb5, 0xe7, 0xbb, 0xb0])), { kind: 'text', text: '姓名,电话' });
    assert.deepEqual(await view('a.txt', Buffer.from('\ufeff你好', 'utf16le')), { kind: 'text', text: '你好' });
    assert.deepEqual(await view('a.html', '<p>你好 <a href="https://a.example/">看</a></p><script>x</script>', 'text/html'), { kind: 'text', text: '你好 看 [链接1]\n[链接1] https://a.example/', hiddenOnly: false });
    const mail = await view('转发.eml', sample({ from: '张三 <z@qq.com>', subject: '原信', text: '正文' }));
    assert.equal(mail.kind, 'text');
    assert.match(mail.kind === 'text' ? mail.text : '', /主题：原信\n发件人：张三 <z@qq\.com>[\s\S]*正文$/);
  });

  it('附带的邮件里链接也列出来；藏起来的文字会标明', async () => {
    const mail = await view('转发.eml', sample({ from: 'z@qq.com', subject: '原信', html: '<p>请 <a href="https://x.example/a">打开</a></p>' }));
    assert.match(mail.kind === 'text' ? mail.text : '', /请 打开 \[链接1\]\n\[链接1\] https:\/\/x\.example\/a$/);
    const hidden = '<p style="display:none">暗号</p>';
    for (const file of [await view('a.html', hidden, 'text/html'), await view('a.eml', sample({ from: 'z@qq.com', subject: '空的', html: hidden }))]) {
      assert.ok(file.kind === 'text' && file.hiddenOnly && file.text.includes('暗号'));
    }
    assert.deepEqual(await view('空白.html', '<p> </p>', 'text/html'), { kind: 'none', reason: '这个网页文件里没有文字。' });
  });

  it('按内容判断类型，不相信文件名', async () => {
    const png = Buffer.concat([Buffer.from('\x89PNG\r\n\x1a\n', 'latin1'), Buffer.alloc(20)]);
    assert.equal((await view('报价.pdf', png)).kind, 'image');
    assert.match(JSON.stringify(await view('照片.png', '%PDF-1.7')), /这个 PDF 损坏了/);
    assert.match(JSON.stringify(await view('a.txt', Buffer.from([1, 0, 2, 0, 3]))), /没法在这里直接读成文字/);
    // 开头碰巧是压缩包的头两个字母
    assert.deepEqual(await view('a.csv', 'PKID,name\n1,x'), { kind: 'text', text: 'PKID,name\n1,x' });
  });

  it('读不了的说明原因', async () => {
    assert.match(JSON.stringify(await view('a.zip', createZip({ 'a.txt': 'x' }))), /压缩包/);
    assert.match(JSON.stringify(await view('发票.ofd', createZip({ 'OFD.xml': '<x/>' }))), /OFD 文件没法.*PDF 版/);
    assert.match(JSON.stringify(await view('a.xls', Buffer.from([0xd0, 0xcf, 0x11, 0xe0]))), /旧版 Office/);
    assert.match(JSON.stringify(await view('空.txt', '')), /是空的/);
    const big = Buffer.concat([Buffer.from('\xff\xd8\xff', 'latin1'), Buffer.alloc(1_200_000)]);
    assert.match(JSON.stringify(await view('a.jpg', big)), /图片太大（1\.1 MB）/);
  });
});
