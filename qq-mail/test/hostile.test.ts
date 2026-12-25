import assert from 'node:assert/strict';
import { describe, it } from 'node:test';
import { createZip } from '../src/http/zip-writer.ts';
import { viewAttachment } from '../src/mail/attachment-text.ts';
import { messageDate } from '../src/mail/body.ts';
import { safeFilename } from '../src/mcp/save.ts';
import { decodeTransfer } from '../src/mime/charset.ts';
import { forwardSubject, replySubject } from '../src/mime/compose.ts';
import { baseSubject, headerAddresses, headerText, parseHeaders, parseMessageIds } from '../src/mime/headers.ts';
import { embedHtml, htmlToText, textToHtml } from '../src/mime/html.ts';
import { officeToText } from '../src/mime/office.ts';
import { draftRecipients } from '../src/mime/recipients.ts';
import { draftHistory, foldForMatch, oneLine, ShownText, splitHistory, tidyText, unwrapFlowed } from '../src/mime/text.ts';

/**
 * 邮件是陌生人写的。有人会故意写很长一串特殊内容，让程序越算越慢；
 * 云端版一卡，连着它的人就都用不了。这里确认每个处理邮件内容的地方都不怕。
 */
const SIZE = 60_000;
const UNITS = [
  'a', '1', ' ', '\t', '\n', ' \n', '\t\n>', '> ', '"', "'", '" ', '<', '>', '<!--', '&', '&#', '=', '=?', '=?utf-8?B?', '-', '- ', '_', '*', '(', '( ', '[', '[1', ')', '.', '. ', ',', ', ', ';', '!', '0', '0.', ':', '@', '@ ', '\\', '\\"', '/*', '/**/', 'a@b.com ',
  '写道', '写道 ', '写道：\u2028', '@写道\u2028', 'On ', 'On \u2028', '发件人:\n', '原始邮件', '回复', '回复 ', 'http://', 'http://!', '<p>', '</p>', '<li>', '<td>', '<del>', '<sup>1', '<a href=http://x>', '\u200d', '\u00a0', '😀',
];
const quoted = (text: string): string => text.replaceAll('"', "'");
const file = (filename: string, type: string, content: string): ReturnType<typeof viewAttachment> => viewAttachment({ id: '2', filename, type, size: content.length, content: Buffer.from(content) });

const JOBS: Record<string, (text: string) => unknown> = {
  网页正文: htmlToText,
  网页样式: (text) => htmlToText(`<p style="font:${quoted(text)}x;opacity:${quoted(text)}x;margin:${quoted(text)}x">a</p>`),
  网页属性: (text) => htmlToText(`<a ${text}>a</a>`),
  网页链接: (text) => htmlToText(`<a href="http://a/${quoted(text)}">${text}</a><img alt="${quoted(text)}">`),
  转发排版: embedHtml,
  回信排版: (text) => textToHtml(`http://a${text}b`),
  信头: (text) => {
    const headers = parseHeaders(Buffer.from(`Subject: Re${text}x\nFrom: "a${text}b" <a@b.com>\nTo: ${text}\nReferences: ${text}\n`));
    baseSubject(headerText(headers, 'subject'));
    replySubject(`回复${text}x`, true);
    forwardSubject(`转发${text}x`, true);
    headerAddresses(headers, 'from');
    headerAddresses(headers, 'to');
    parseMessageIds(headers.get('references')?.[0]);
  },
  日期: (text) => messageDate({}, `Tue, 1 Dec 2026${text}x`),
  引用历史: (text) => {
    splitHistory(text);
    draftHistory(text, true);
    draftHistory(text, false);
    const shown = new ShownText();
    shown.add(text);
    shown.covers(`${text}a`);
  },
  收件人: (text) => draftRecipients([text.slice(0, 20_000)]),
  文字清理: (text) => [tidyText(`a${text}a`), oneLine(text), foldForMatch(text), unwrapFlowed(text, true)],
  文件名: (text) => safeFilename(`a${text}b.pdf`),
  传输编码: (text) => [decodeTransfer(Buffer.from(text), 'base64'), decodeTransfer(Buffer.from(text), 'quoted-printable')],
  文字附件: (text) => file('a.txt', 'text/plain', text),
  网页附件: (text) => file('a.html', 'text/html', `<meta ${text}`),
  邮件附件: (text) => file('a.eml', 'message/rfc822', `Subject: ${text.replaceAll('\n', ' ')}\nContent-Type: multipart/mixed; boundary="-"\n\n${text}`),
};

describe('故意写来拖慢程序的内容', () => {
  for (const [name, job] of Object.entries(JOBS)) {
    it(name, async () => {
      for (const unit of UNITS) {
        const text = unit.repeat(Math.ceil(SIZE / unit.length)).slice(0, SIZE);
        const started = performance.now();
        await job(text);
        const spent = performance.now() - started;
        assert.ok(spent < 1000, `${JSON.stringify(unit)} 重复 ${SIZE} 个字，用了 ${Math.round(spent)} 毫秒`);
      }
    });
  }

  it('Word 和 Excel 文件', () => {
    const book = { 'xl/workbook.xml': '<workbook><sheets><sheet name="s" r:id="a"/></sheets></workbook>' };
    const styles = (code: string): string => `<styleSheet><numFmts><numFmt numFmtId="180" formatCode="${code}"/></numFmts><cellXfs><xf numFmtId="180"/></cellXfs></styleSheet>`;
    for (const unit of ['<c>', '<v>1</v></c>', '<c r="A1"><v>1</v></c>', '<v>\t', '<row>', '</row>', '\t', '[', '&', '<']) {
      const text = unit.repeat(200_000 / unit.length);
      const started = performance.now();
      officeToText(createZip({ ...book, 'xl/worksheets/sheet1.xml': `<worksheet><sheetData><row>${text}` }));
      officeToText(createZip({ ...book, 'xl/styles.xml': styles(text), 'xl/worksheets/sheet1.xml': `<worksheet><sheetData><row><c s="0" t="str"><v>a${text}a</v></c></row></sheetData></worksheet>` }));
      officeToText(createZip({ 'word/document.xml': `<w:document><w:body><w:tbl><w:tr><w:tc><w:p><w:t>a${text}` }));
      assert.ok(performance.now() - started < 1500, `${unit} 用了 ${Math.round(performance.now() - started)} 毫秒`);
    }
  });
});
