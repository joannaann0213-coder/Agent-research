import assert from 'node:assert/strict';
import { describe, it } from 'node:test';
import PostalMime from 'postal-mime';
import { decodeBytes, decodeQuotedPrintable, decodeTransfer } from '../src/mime/charset.ts';
import {
  buildRaw,
  dedupeRecipients,
  forwardSubject,
  type OriginalMessage,
  replyRecipients,
  replyReferences,
  replySubject,
  withOriginal,
} from '../src/mime/compose.ts';
import { baseSubject, decodeWords, headerAddresses, headerText, parseHeaders, parseMessageIds } from '../src/mime/headers.ts';
import { embedHtml, htmlToText, textToHtml } from '../src/mime/html.ts';
import { draftRecipients, parseRecipients } from '../src/mime/recipients.ts';
import { describeLayout } from '../src/mime/structure.ts';
import { draftHistory, foldForMatch, ShownText, splitHistory, stripInvisible, truncate, unwrapFlowed } from '../src/mime/text.ts';
import { gbk } from './support/gbk.ts';

describe('字符编码', () => {
  it('声明 gb2312 但用了 GBK/GB18030 扩展字，也能正确显示', () => {
    // 「镕」「喆」不在 GB2312 里
    assert.equal(decodeBytes(gbk('朱镕基、陶喆'), 'gb2312'), '朱镕基、陶喆');
  });

  it('没有声明或声明成 us-ascii 时，按内容判断是 GBK 还是 UTF-8', () => {
    assert.equal(decodeBytes(gbk('您好，附件请查收'), undefined), '您好，附件请查收');
    assert.equal(decodeBytes(gbk('您好，附件请查收'), 'us-ascii'), '您好，附件请查收');
    assert.equal(decodeBytes(Buffer.from('您好'), 'us-ascii'), '您好');
    assert.equal(decodeBytes(gbk('会议通知'), 'iso-8859-1'), '会议通知');
  });

  it('声明 utf-8 实际是 GBK，按 GBK 显示；西欧文字不会被误认成中文', () => {
    assert.equal(decodeBytes(gbk('发票已开具'), 'utf-8'), '发票已开具');
    assert.equal(decodeBytes(Buffer.from('café résumé', 'latin1'), 'iso-8859-1'), 'café résumé');
  });

  it('内容在一个字中间被截断时不出现乱码', () => {
    const utf8 = Buffer.from('中文内容');
    assert.equal(decodeBytes(utf8.subarray(0, utf8.length - 1), 'utf-8', { partial: true }), '中文内');
    const gb = gbk('中文内容');
    assert.equal(decodeBytes(gb.subarray(0, gb.length - 1), 'gbk', { partial: true }), '中文内');
  });

  it('不认识的编码名不会报错', () => {
    assert.equal(decodeBytes(Buffer.from('中文'), 'x-no-such-charset'), '中文');
  });

  it('quoted-printable：软换行、小写十六进制、结尾截断', () => {
    assert.equal(decodeQuotedPrintable(Buffer.from('a=\r\nb=3d=3D  =\nc')).toString(), 'ab==  c');
    assert.equal(decodeQuotedPrintable(Buffer.from('ab=E4=B')).toString('latin1'), 'ab\u00e4');
    assert.equal(decodeQuotedPrintable(Buffer.from('1 = 2 ok')).toString(), '1 = 2 ok');
  });

  it('多段各自补位的 base64 拼在一起也能解开', () => {
    const joined = `${Buffer.from('a').toString('base64')}\r\n${Buffer.from('bc').toString('base64')}\r\n`;
    assert.equal(decodeTransfer(Buffer.from(joined), 'BASE64').toString(), 'abc');
  });
});

describe('信头', () => {
  const word = (text: string, charset = 'gb18030'): string => `=?${charset}?B?${gbk(text).toString('base64')}?=`;

  it('解码 QQ 邮箱常见的 gb18030 主题和发件人', () => {
    const headers = parseHeaders(Buffer.from(`Subject: ${word('回复：季度报表')}\r\nFrom: "${word('张三')}" <10001@qq.com>\r\n\r\n`));
    assert.equal(headerText(headers, 'subject'), '回复：季度报表');
    assert.deepEqual(headerAddresses(headers, 'from'), [{ name: '张三', address: '10001@qq.com' }]);
  });

  it('一个汉字被拆到两个编码字里，拼起来再解码', () => {
    const bytes = gbk('季度报表');
    const split = `=?gbk?B?${bytes.subarray(0, 3).toString('base64')}?=\r\n =?gbk?B?${bytes.subarray(3).toString('base64')}?=`;
    assert.equal(headerText(parseHeaders(Buffer.from(`Subject: ${split}\r\n`)), 'subject'), '季度报表');
  });

  it('base64 从中间截断的两个编码字', () => {
    const encoded = Buffer.from('订单已发货').toString('base64');
    assert.equal(decodeWords(`=?utf-8?B?${encoded.slice(0, 7)}?= =?utf-8?B?${encoded.slice(7)}?=`), '订单已发货');
  });

  it('编码字之间的空白不显示，编码字和普通文字之间的空白要保留', () => {
    assert.equal(decodeWords('=?utf-8?Q?=E4=BD=A0?= =?utf-8?Q?=E5=A5=BD?='), '你好');
    assert.equal(decodeWords('Hi =?utf-8?Q?=E4=BD=A0?= there'), 'Hi 你 there');
    assert.equal(decodeWords('=?utf-8?Q?a_b?= c'), 'a b c');
  });

  it('信头里直接写 GBK 字节（不合规但常见）', () => {
    const raw = Buffer.concat([Buffer.from('Subject: '), gbk('面试通知'), Buffer.from('\r\nX-A: 1\r\n')]);
    assert.equal(headerText(parseHeaders(raw), 'subject'), '面试通知');
  });

  it('多个收件人、分组、没有名字的地址', () => {
    const headers = parseHeaders(Buffer.from('To: a@qq.com, "Li, Si" <b@qq.com>, 团队: c@qq.com, d@qq.com;\r\n'));
    assert.deepEqual(
      headerAddresses(headers, 'to').map((item) => item.address),
      ['a@qq.com', 'b@qq.com', 'c@qq.com', 'd@qq.com'],
    );
  });

  it('Message-ID 列表和主题前缀', () => {
    assert.deepEqual(parseMessageIds('<a@x>\r\n <b@y> junk <a@x>'), ['<a@x>', '<b@y>']);
    assert.equal(baseSubject('回复：Re: 转发: [回复] 报价 单'), '报价 单');
    assert.equal(baseSubject('Re[2]: hello'), 'hello');
    assert.equal(baseSubject('研发进展'), '研发进展');
  });
});

describe('HTML 转文字', () => {
  it('段落、换行、表格、列表', () => {
    const { text } = htmlToText(
      '<style>.a{}</style><p>您好：</p><div>第一行<br>第二行</div><table><tr><th>项目</th><th>金额</th></tr><tr><td><p>房租</p></td><td>3,000</td></tr></table><ul><li>一<li>二</ul>',
    );
    assert.equal(text, '您好：\n\n第一行\n第二行\n\n项目 | 金额\n房租 | 3,000\n\n- 一\n- 二');
  });

  it('略过人看不见的文字，字号重新设大的部分保留', () => {
    const { text, hiddenOnly } = htmlToText(
      '<div style="DISPLAY: none">隐藏一</div><span style="font-size:0px">隐藏二<b style="font-size:14px">可见</b></span><p style="opacity:0">隐藏三</p><div style="max-height:0;overflow:hidden">隐藏四</div><p>正文</p>',
    );
    assert.equal(text, '可见\n\n正文');
    assert.equal(hiddenOnly, false);
  });

  it('人看得见的不能漏：格子宽度写 0、只对 Outlook 隐藏、外层隐藏里层又显示', () => {
    const cases: [string, string][] = [
      ['<table><tr><td>物流</td><td style="max-width:0;overflow:hidden;text-overflow:ellipsis">已签收</td></tr></table>', '物流 | 已签收'],
      ['<a href="https://a.com/x" style="display:inline-block;mso-hide:all">立即查看</a>', '立即查看 [链接1]'],
      ['<div style="visibility:hidden">看不见<p style="visibility:visible">看得见</p></div>', '看得见'],
      ['<span style="font:0/0 a">看不见<b style="font:bold 700 12px/1.5 宋体">看得见</b></span>', '看得见'],
      ['<p style="display:none;display:block">看得见</p><p style="display:none !important;display:block">看不见</p>', '看得见'],
      ['<!-->前<p>中</p><!--->后<!-- 藏 --!>尾<!--[if mso]>藏<![endif]-->', '前\n\n中\n\n后尾'],
      ['<span style="display:block">第一行</span><span style="display:block">第二行</span>', '第一行\n第二行'],
    ];
    for (const [html, expected] of cases) assert.equal(htmlToText(html).text, expected, html);
    assert.equal(embedHtml('<!-->前<p>中</p><!-- 藏 -->'), '前<p>中</p>');
  });

  it('划掉的价格、上标不会和旁边的数字连成一个数', () => {
    const cases: [string, string][] = [
      ['应付：<del>1200</del>800 元', '应付：~~1200~~800 元'],
      ['<s>原价 <b>99</b></s> <span style="text-decoration:line-through">88</span> 现价 66', '~~原价 99~~ ~~88~~ 现价 66'],
      ['<p><strike>第一段<div>第二段</div></strike>之后</p>', '~~第一段\n\n第二段~~\n之后'],
      ['<p style="text-decoration:line-through">旧<div>新</div>', '~~旧~~\n\n新'],
      ['<del><a href="https://a.com/x">旧链接</a></del><del> </del>', '~~旧链接 [链接1]~~'],
      ['面积 10<sup>2</sup>，120m<sup>2</sup>共 1<sup>st</sup> 10<sup>-3</sup>5 价格<sup>1</sup>', '面积 10^2，120m^2共 1st 10^-3 5 价格^1'],
      ['H<sub>2</sub>O log<sub>2</sub>8 品牌<sup>®</sup>', 'H2O log2 8 品牌®'],
    ];
    for (const [html, expected] of cases) assert.equal(htmlToText(html).text, expected, html);
  });

  it('全是隐藏文字时说明是隐藏的', () => {
    assert.deepEqual(htmlToText('<div style="display:none">暗号</div>'), { text: '暗号', links: [], hiddenOnly: true });
    // 隐藏的写法很多，都不能当成看得见的正文；只剩列表符号和横线也不算有内容
    for (const style of ['display:none ! important', 'display:/* x */none', 'display:n\\6fne', "font-family:'/*';display:none", 'visibility:hidden', 'font-size:0', 'opacity:0!important']) {
      for (const content of ['暗号', '<ul><li>暗号</li></ul>', '<p>暗号</p><hr>', '<ol><li><p>暗号</p></li></ol>']) {
        const { text, hiddenOnly } = htmlToText(`<div style="${style}">${content}</div>`);
        assert.ok(hiddenOnly && text.includes('暗号'), `${style} ${content}`);
      }
    }
    assert.deepEqual(htmlToText('<ul><li><span style="display:none">暗号</span></li></ul><hr>').hiddenOnly, true);
    assert.equal(htmlToText('<hr><ul><li></li></ul>').text, '');
    assert.equal(htmlToText('<pre>  </pre><div style="display:none">暗号</div>').hiddenOnly, true);
    // 一条写得奇怪，不影响旁边的；浏览器不认的写法不算隐藏
    for (const odd of ['background:url(//a.com/*b.png)', "background:url(it's.png)", "font-family:'a", 'color:/*']) assert.equal(htmlToText(`<p style="${odd};display:none">暗号</p><p>正文</p>`).text, '正文', odd);
    for (const shown of ['display\\:none', 'dis/**/play:none', 'display:none\\9', 'font-size:0\\9']) assert.equal(htmlToText(`<p style="${shown}">看得见</p>`).hiddenOnly, false, shown);
    assert.equal(htmlToText(`<p style="font-family:'${'a'.repeat(9_000_000)}'">正文</p>`).text, '正文');
  });

  it('列表里包着段落时，符号和文字在同一行', () => {
    assert.equal(htmlToText('<ol><li><p>一</p><p>补充</p></li><li></li><li><div>三</div><ul><li><b>子项</b></li></ul></li></ol>').text, '1. 一\n\n补充\n\n3. 三\n  - 子项');
  });

  it('链接编号，脚本链接不列出', () => {
    const { text, links } = htmlToText(
      '<a href="https://a.com/?x=1&amp;y=2">查看</a> <a href="https://a.com/?x=1&amp;y=2">再看</a> <a href="javascript:x()">坏</a> <a href="https://b.com">b.com</a>',
    );
    assert.equal(text, '查看 [链接1] 再看 [链接1] 坏 b.com');
    assert.deepEqual(links, [{ url: 'https://a.com/?x=1&y=2', text: '查看' }]);
  });

  it('文字写的网址和真实网址不同时，两个都能看到', () => {
    const { text, links } = htmlToText('<a href="https://evil.example/login">https://mail.qq.com</a>');
    assert.equal(text, 'https://mail.qq.com [链接1]');
    assert.equal(links[0]?.url, 'https://evil.example/login');
  });

  it('恶意构造的大段内容不会卡住', () => {
    const n = 100_000;
    const started = performance.now();
    for (const html of ['<div>'.repeat(n), '</b><i>'.repeat(n), '<!--'.repeat(n), '<a b="'.repeat(n), '<'.repeat(n), '<p><span>'.repeat(n), `<a ${' '.repeat(n)}`, '<!'.repeat(n), '<body '.repeat(n), '<title></title'.repeat(n)]) {
      htmlToText(html);
      embedHtml(html);
    }
    assert.ok(performance.now() - started < 5000);
  });

  it('转发时保留排版，去掉脚本、注释和整页标签', () => {
    assert.equal(
      embedHtml('<!DOCTYPE html><html><head><meta charset="gbk"><title>t</title><style>p{color:red}</style></head><body bgcolor="#fff"><!-- c --><p title="a>b">你好</p><SCRIPT>x</SCRIPT></body></html>'),
      '<style>p{color:red}</style><p title="a>b">你好</p>',
    );
  });

  it('写信时纯文字转 HTML：转义、保留缩进、网址可点', () => {
    const html = textToHtml('a <b>\n\n  看 https://a.com/x。');
    assert.match(html, /a &#60;b&#62;/);
    assert.match(html, /<div><br><\/div>/);
    assert.match(html, /&nbsp; ?看 <a href="https:\/\/a\.com\/x">/);
  });
});

describe('文字清理', () => {
  it('去掉零宽字符、方向控制符和 Unicode 标签字符，保留表情组合', () => {
    assert.equal(stripInvisible('你\u200b好\u202e\u{e0041}\u{e0042}'), '你好');
    assert.equal(stripInvisible('👨\u200d👩\u200d👧'), '👨\u200d👩\u200d👧');
    assert.equal(stripInvisible('a\u200db'), 'ab');
  });

  it('全角半角、大小写不影响匹配', () => {
    assert.equal(foldForMatch('ＡＢＣ　发票'), 'abc 发票');
  });

  it('截断不切断表情', () => {
    assert.equal(truncate('ab😀c', 3), 'ab…');
  });

  it('format=flowed 还原', () => {
    assert.equal(unwrapFlowed('你好 \r\n世界\r\n> 引 \r\n> 用\r\n-- \r\n签名', false), '你好 世界\n> 引 用\n-- \n签名');
    assert.equal(unwrapFlowed('中 \n文', true), '中文');
  });

  it('去掉各家邮箱的引用历史', () => {
    const cases = [
      '收到，谢谢。\n\n------------------ 原始邮件 ------------------\n发件人: a\n旧内容',
      '收到，谢谢。\n\n发件人： 张三\n发送时间： 2026年1月1日\n旧内容',
      '收到，谢谢。\n\n在 2026-01-01 10:00:00，"张三" <a@163.com> 写道：\n> 旧内容',
      '收到，谢谢。\n\nOn Thu, Jan 1, 2026 at 10:00 AM Zhang <a@gmail.com> wrote:\n> old',
      '收到，谢谢。\n\n> 旧内容\n> 旧内容',
    ];
    for (const text of cases) assert.equal(splitHistory(text).own, '收到，谢谢。', text);
    assert.match(splitHistory(cases[0]!).history, /^-+ 原始邮件 -+\n发件人: a\n旧内容$/);
    assert.deepEqual(splitHistory('> 问题一\n同意\n> 问题二\n不同意'), { own: '> 问题一\n同意\n> 问题二\n不同意', history: '' });
    const onlyQuote = '------------------ 原始邮件 ------------------\n只有引用';
    assert.deepEqual(splitHistory(onlyQuote), { own: onlyQuote, history: '' });
    assert.equal(splitHistory(`收到。\n${'_'.repeat(32)}\n发件人: 张三 <a@b.com>\n旧内容`).own, '收到。');
    assert.equal(splitHistory('ok\n\nOn Thursday, January 1, 2026 at 10:00 AM Zhang\nSan <a@gmail.com>\nwrote:\n\n> old').own, 'ok');
  });

  it('正文自己的横线和「写道：」不是引用', () => {
    for (const text of [`报价如下\n${'_'.repeat(30)}\n单价 100 元`, '他在合同里写道：\n三天内付款', '客户来信：\n\n想改期', 'On Monday we will meet.\nBring the file.']) {
      assert.deepEqual(splitHistory(text), { own: text, history: '' });
    }
  });

  it('引用的内容和前面某一封从头到尾一样，才算重复', () => {
    const shown = new ShownText();
    shown.add('第一条 [链接1]\n第二条\n----\n张三');
    shown.add('可以\n\n------------------ 原始邮件 ------------------\n发件人: 李四\n\n再早的一封');
    const quote = (...lines: string[]): string => ['------------------ 原始邮件 ------------------', '发件人: 张三 <a@b.com>', '发送时间: 2026年1月1日', '', ...lines].join('\n');
    assert.equal(shown.covers(quote('第一条 [链接7]', '> 第二条', '====', '张三')), true);
    assert.equal(shown.covers(quote('第一条第', '二条')), true, '换行位置不同、只引用前面一部分');
    assert.equal(shown.covers(quote('可以', '', '发件人: 李四', '日期: 昨天', '', '再早的一封')), true, '引用里再套引用');
    assert.equal(shown.covers('On Thursday, Jan 1, 2026 Zhang\n<a@b.com> wrote:\n> 第一条'), true);
    assert.equal(shown.covers('On Thursday, Jan 1, 2026 Zhang <a@b.com> wrote:\n> 没见过的'), false);
    // 在引用里逐条写的答复，哪怕只有一个符号，或者这句话前面有人说过
    for (const answer of ['同意', '可以', '√', '👍', '❌']) assert.equal(shown.covers(quote('第一条', answer, '第二条')), false, answer);
    // 信头只认紧跟在分隔线下面的，正文里的「时间：」是内容
    assert.equal(shown.covers(quote('第一条', '时间：改到周五')), false);
  });

  it('各家邮箱回信的排版：认得出引用，逐条写在里面的答复不丢', () => {
    const body = '<div>方案一：刷白墙</div><table><tr><td>人工</td><td>3,000</td></tr></table><ul><li><p>先铲墙</p></li></ul><p>详见 <a href="https://a.example/x">链接</a></p><hr><div>老周</div>';
    const head = (time: string, line = (name: string, value: string): string => `<div><b>${name}</b>&nbsp;${value}</div>`): string => [['发件人：', '老周 &lt;zhou@163.com&gt;'], [time, '2026年11月1日 18:00'], ['收件人：', 'tester@qq.com'], ['主题：', '装修方案']].map(([name, value]) => line(name!, value!)).join('');
    const quote = (content: string): string => `<blockquote style="margin:0 0 0 .8ex">${content}</blockquote>`;
    const styles: Record<string, (own: string, old: string) => string> = {
      'QQ 邮箱': (own, old) => `<div>${own}</div><div><br></div><div>------------------&nbsp;原始邮件&nbsp;------------------</div><div style="background:#efefef">${head('发送时间:')}</div><div><br></div>${old}`,
      '新版 QQ 邮箱': (own, old) => `<div>${own}</div><div><br></div><div>原始邮件</div>${head('发件时间：')}<div><br></div>${quote(old)}`,
      网易: (own, old) => `<div>${own}</div><br><p>在 2026-11-01 18:00:00，"老周" &lt;zhou@163.com&gt; 写道：</p>${quote(old)}`,
      网易邮箱大师: (own, old) => `<div>${own}</div><div>---- 回复的原邮件 ----</div><table>${head('日期', (name, value) => `<tr><td>${name.replace('：', '')}</td><td>${value}</td></tr>`)}</table>${quote(old)}`,
      Gmail: (own, old) => `<div>${own}</div><br><div><div>老周 &lt;<a href="mailto:zhou@163.com">zhou@163.com</a>&gt; 于2026年11月1日周日 18:00写道：<br></div>${quote(old)}</div>`,
      'Gmail 英文': (own, old) => `<div>${own}</div><br><div>On Sun, Nov 1, 2026 at 6:00 PM 老周 &lt;<a href="mailto:zhou@163.com">zhou@163.com</a>&gt; wrote:<br></div>${quote(old)}`,
      Outlook: (own, old) => `<p>${own}</p><div style="border-top:solid #E1E1E1 1.0pt"><p>${head('发送时间:', (name, value) => `<b>${name}</b> ${value}<br>`)}</p></div><p>&nbsp;</p>${old}`,
      阿里邮箱: (own, old) => `<div>${own}</div><div>${'-'.repeat(66)}</div>${head('日　期：')}<div><br></div>${old}`,
    };
    for (const [name, make] of Object.entries(styles)) {
      const first = htmlToText(make('预算多少？', body)).text;
      const second = htmlToText(make('两万以内', make('预算多少？', body))).text;
      const answered = htmlToText(make('见下', body.replace('<p>详见', '<div>可以</div><p>详见'))).text;
      const shown = new ShownText();
      shown.add(htmlToText(body).text);
      assert.ok(shown.covers(splitHistory(first).history), name);
      shown.add(first);
      const { own, history } = splitHistory(second);
      assert.ok(history !== '' && shown.covers(history), `${name}，引用两层`);
      assert.equal(own.replace(/\n+-+$/, ''), '两万以内', name);
      assert.equal(shown.covers(splitHistory(answered).history), false, `${name}，逐条答复`);
      const draft = draftHistory(first, true);
      assert.ok(!draft.unsure && draft.history.includes('刷白墙') && !draft.history.includes('预算'), `${name}，改草稿`);
    }
  });

  it('改草稿时分出引用的原邮件，用户自己的旧话不算', () => {
    const none = (unsure = false): { history: string; unsure: boolean } => ({ history: '', unsure });
    const kept = (history: string): { history: string; unsure: boolean } => ({ history, unsure: false });
    const dashed = '------------------ 原始邮件 ------------------\n发件人: a';
    const outlook = '发件人：老周 <zhou@163.com>\n发送时间：2026年1月1日\n主题：报价\n\n总价三万';
    assert.deepEqual(draftHistory(`新的话\n\n${dashed}`, false), kept(dashed));
    assert.deepEqual(draftHistory(dashed, false), kept(dashed));
    assert.deepEqual(draftHistory(`请看\n\n${outlook}`, false), kept(outlook), '别的软件写的转发草稿');
    assert.deepEqual(draftHistory(`请看\n\n${outlook.replace(' <zhou@163.com>', '')}`, true), kept(outlook.replace(' <zhou@163.com>', '')));
    assert.deepEqual(draftHistory('寄件人：张三\n时间：周三\n> 摘录', false), none(true));
    assert.deepEqual(draftHistory('好的\n\n> 旧内容', true), kept('> 旧内容'));
    assert.deepEqual(draftHistory('On Jan 1, 2026, a@b.com wrote:\n\n> old', true), kept('On Jan 1, 2026, a@b.com wrote:\n\n> old'));
    // 用户自己在转述，下面没有引用行
    assert.deepEqual(draftHistory('根据 2024-01-05 客户来信：\n1. 甲\n2. 乙', true), none(true));
    assert.deepEqual(draftHistory(`根据 2024-01-05 客户来信：\n1. 甲\n\n${dashed}`, true), { history: dashed, unsure: true });
    assert.deepEqual(draftHistory('你好\n-- 邮件 --\n旧话', true), none());
    assert.deepEqual(draftHistory('就这些。', true), none());
  });
});

describe('邮件结构', () => {
  it('混合邮件：正文、内嵌图、附件分得清', () => {
    const layout = describeLayout({
      type: 'multipart/mixed',
      childNodes: [
        {
          part: '1',
          type: 'multipart/related',
          childNodes: [
            {
              part: '1.1',
              type: 'multipart/alternative',
              childNodes: [
                { part: '1.1.1', type: 'text/plain', parameters: { charset: 'gb18030' }, encoding: 'base64', size: 40 },
                { part: '1.1.2', type: 'text/html', parameters: { charset: 'gb18030' }, encoding: 'base64', size: 400 },
              ],
            },
            { part: '1.2', type: 'image/png', id: '<img1@qq>', encoding: 'base64', size: 780, disposition: 'inline' },
          ],
        },
        { part: '2', type: 'application/pdf', encoding: 'base64', size: 7800, disposition: 'attachment', dispositionParameters: { filename: '合同.pdf' } },
      ],
    });
    assert.equal(layout.sections.length, 1);
    assert.equal(layout.sections[0]?.plain?.part, '1.1.1');
    assert.equal(layout.sections[0]?.html?.part, '1.1.2');
    assert.deepEqual(layout.inlineImages.map((item) => item.contentId), ['img1@qq']);
    assert.deepEqual(layout.attachments.map((item) => item.filename), ['合同.pdf']);
  });

  it('只有一个部分的邮件用分段号 1；带文件名的正文也认得出来', () => {
    assert.equal(describeLayout({ type: 'text/html', encoding: '8bit', size: 10 }).sections[0]?.html?.part, '1');
    const named = describeLayout({ type: 'text/html', parameters: { name: 'body.html' }, size: 10 });
    assert.equal(named.sections.length, 1);
    assert.equal(named.attachments.length, 0);
  });

  it('附带的整封邮件当作附件', () => {
    const layout = describeLayout({
      type: 'multipart/mixed',
      childNodes: [
        { part: '1', type: 'text/plain', size: 5 },
        { part: '2', type: 'message/rfc822', envelope: { subject: '旧邮件' }, childNodes: [{ part: '2', type: 'text/plain', size: 5 }], size: 99 },
      ],
    });
    assert.deepEqual(layout.attachments.map((item) => item.filename), ['旧邮件.eml']);
  });
});

describe('写信', () => {
  const original: OriginalMessage = {
    messageId: '<m2@qq.com>',
    inReplyTo: ['<m1@qq.com>'],
    references: ['<m0@qq.com>', '<m1@qq.com>'],
    subject: '报价',
    from: [{ name: '张三', address: 'zhang@qq.com' }],
    replyTo: [],
    to: [
      { name: '', address: 'Me@qq.com' },
      { name: '李四', address: 'li@163.com' },
    ],
    cc: [{ name: '王五', address: 'wang@qq.com' }],
    date: new Date('2026-12-24T07:05:00Z'),
    text: '单价 100 元 <含税>',
    html: '<html><head><title>x</title></head><body onload="x()"><script>alert(1)</script><p>单价</p></body></html>',
  };

  it('收件人写法：中文标点、带名字、重复', () => {
    assert.deepEqual(parseRecipients('张三 <a@qq.com>；b@163.com，c@x.cn', '收件人'), [
      { name: '张三', address: 'a@qq.com' },
      { name: '', address: 'b@163.com' },
      { name: '', address: 'c@x.cn' },
    ]);
    const deduped = dedupeRecipients({ to: parseRecipients('a@qq.com', ''), cc: parseRecipients('A@qq.com, b@qq.com', ''), bcc: [] });
    assert.deepEqual(deduped.cc, [{ name: '', address: 'b@qq.com' }]);
  });

  it('收件人写错时说清楚是哪一个', () => {
    assert.throws(() => parseRecipients(['a@qq.com', '老王'], '收件人'), /「老王」不是有效的邮箱地址/);
    assert.throws(() => parseRecipients('a@qq', '抄送'), /抄送里的「a@qq」/);
  });

  it('两个地址没隔开时指出来，不会悄悄漏掉后一个', () => {
    for (const value of ['a@b.com b@c.com', '张三 a@b.com 李四 b@c.com', '张三 <a@b.com> 李四 <b@c.com>']) {
      assert.throws(() => parseRecipients(['x@qq.com', value], '收件人'), /收件人里的「.*b@c\.com.*」不止一个地址，请用逗号隔开/);
    }
    assert.deepEqual(parseRecipients(['"b@c.com" <a@b.com>', 'a@qq.com <a@qq.com>', 'c@d.com (王五)', '"Smith, John" <j@x.com>', '同事: e@x.com, F@x.com;', 'undisclosed-recipients:;'], ''), [
      { name: 'b@c.com', address: 'a@b.com' },
      { name: '', address: 'a@qq.com' },
      { name: '王五', address: 'c@d.com' },
      { name: 'Smith, John', address: 'j@x.com' },
      { name: '', address: 'e@x.com' },
      { name: '', address: 'F@x.com' },
    ]);
    assert.throws(() => parseRecipients('张三、李四 <b@c.com>', '收件人'), /收件人里的「张三」不是有效的邮箱地址/);
    assert.throws(() => parseRecipients(['a@b.com', '张三 <>'], '收件人'), /收件人里的「张三 <>」不是有效的邮箱地址/);
    assert.deepEqual(parseRecipients('a@例子.中国 b@x.xn--p1ai'.split(' '), '').length, 2);
    for (const value of ['<>', 'a@b.com.', 'a@.com', 'a@b..com', 'a@b.com张三', 'a@b', 'a@b.c', '张三：a@b.com', `${'a'.repeat(250)}@b.com`]) assert.throws(() => parseRecipients(value, '抄送'), /抄送里的「.*」不是有效的邮箱地址/, value);
  });

  it('名字里长得像地址的，不会变成多出来的收件人', () => {
    const cases: [string, string, string][] = [
      ['info@old.com <billing@new.com>', 'info@old.com', 'billing@new.com'],
      ['张三@公司 <z@x.com>', '张三@公司', 'z@x.com'],
      ['张三@公司 销售部 <z@x.com>', '张三@公司 销售部', 'z@x.com'],
      ['"张三 a@x.com" <z@x.com>', '张三 a@x.com', 'z@x.com'],
      ['=?utf-8?Q?a@x.com?=', '', 'a@x.com'],
      ['=?utf-8?Q?a@x.com?= <=?utf-8?B?YkB4LmNvbQ==?=>', 'a@x.com', 'b@x.com'],
      ["'a@qq.com' <a@qq.com>", '', 'a@qq.com'],
      ['"a@x.com"', '', 'a@x.com'],
      ['=?utf-8?Q?a, b?= <c@x.com>', 'a, b', 'c@x.com'],
      ['=?utf-8?B?5byg?= =?utf-8?B?5LiJ?= <mailto:c@x.com>', '张三', 'c@x.com'],
      ['a@qq.com (备注 (里面还有一层), 逗号)', '备注 (里面还有一层), 逗号', 'a@qq.com'],
      ['张三 (销售部) <a@qq.com>', '张三', 'a@qq.com'],
      ['mailto:a@qq.com', '', 'a@qq.com'],
      ['a@qq.com, (备注)', '', 'a@qq.com'],
    ];
    for (const [value, name, address] of cases) {
      assert.deepEqual(draftRecipients([value]), { list: [{ name, address }], unclear: [] }, value);
      assert.deepEqual(parseRecipients(value, '收件人'), [{ name, address }], value);
    }
    // 没隔开、但看得清楚的两个地址：草稿里都算收件人
    assert.deepEqual(draftRecipients(['张三 <a@b.com> 李四 <b@c.com>', 'x@y.com z@y.com']), {
      list: [{ name: '张三', address: 'a@b.com' }, { name: '李四', address: 'b@c.com' }, { name: '', address: 'x@y.com' }, { name: '', address: 'z@y.com' }],
      unclear: [],
    });
    // 看不出是谁的不猜，都指出来
    for (const value of ['a@x.com 李四 <b@x.com>', 'a@x.com b@x.com <c@x.com>', '王五', '(a@x.com)', '=?utf-8?B?546L5LqU?=', '王五 <>']) {
      assert.deepEqual(draftRecipients(['ok@x.com', value]), { list: [{ name: '', address: 'ok@x.com' }], unclear: [value.replace(/=\?.*\?=/, '王五')] }, value);
      assert.throws(() => parseRecipients(['ok@x.com', value], '收件人'), /收件人里的「.*」(?:不是有效的邮箱地址|不止一个地址)/, value);
    }
  });

  it('不管怎么排列，写出来的地址都不会悄悄不见', () => {
    const kinds: ((n: number) => string)[] = [(n) => `a${n}@x.com`, (n) => `<g${n}@x.com>`, (n) => `词${n}`, (n) => `"q${n}@x.com"`, (n) => `(n${n}@x.com)`, () => ','];
    const visit = (parts: string[]): void => {
      const source = parts.join(' ');
      const { list, unclear } = parts.length > 0 ? draftRecipients([source]) : { list: [], unclear: [] };
      parts.forEach((part, index) => {
        const address = part.replace(/[<>"()]/g, '');
        if (!part.includes('@') || unclear.some((text) => text.includes(address))) return;
        const times = list.filter((person) => person.address === address).length;
        const asName = list.some((person) => (/^["(]/.test(part) ? person.name.includes(address) : person.name === address));
        const segment = source.split(',')[parts.slice(0, index).filter((item) => item === ',').length]!;
        // 括号里的备注可以略过，只要同一段里有别的收件人
        const asNote = part.startsWith('(') && list.some((person) => segment.includes(person.address));
        assert.ok(times === (part.startsWith('(') ? 0 : 1) || (times === 0 && !part.startsWith('<') && asName) || asNote, `${source} 里的 ${address}：${JSON.stringify({ list, unclear })}`);
      });
      if (parts.length < 4) for (const kind of kinds) visit([...parts, kind(parts.length)]);
    };
    visit([]);
  });

  it('收件人里夹带换行不能变成新的信头', async () => {
    const [to] = parseRecipients('"x\r\nBcc: evil@x.com" <a@qq.com>', '收件人');
    const raw = await buildRaw(
      { from: { name: '我', address: 'me@qq.com' }, to: [to!], cc: [], bcc: [], subject: 'a\r\nBcc: evil@x.com', text: 'x', html: 'x', messageId: '<1@qq.com>', date: new Date(0) },
      { keepBcc: true },
    );
    assert.equal(parseHeaders(raw).has('bcc'), false);
  });

  it('回复：全部回复不包含自己；回复自己发的信时发给原收件人', () => {
    assert.deepEqual(replyRecipients(original, 'me@qq.com', false), { to: original.from, cc: [] });
    const all = replyRecipients(original, 'me@qq.com', true);
    assert.deepEqual(all.to.map((item) => item.address), ['zhang@qq.com', 'li@163.com']);
    assert.deepEqual(all.cc.map((item) => item.address), ['wang@qq.com']);
    assert.deepEqual(
      replyRecipients(original, 'zhang@qq.com', false).to.map((item) => item.address),
      ['Me@qq.com', 'li@163.com'],
    );
    assert.deepEqual(replyReferences(original), { inReplyTo: '<m2@qq.com>', references: ['<m0@qq.com>', '<m1@qq.com>', '<m2@qq.com>'] });
  });

  it('「已发送」里用另一个地址发出的信，跟进时也是写给对方', () => {
    const sent = { ...original, from: [{ name: '我', address: 'me@foxmail.com' }], to: [{ name: '', address: 'zhang@163.com' }], cc: [{ name: '', address: 'ME@foxmail.com' }, { name: '', address: 'li@163.com' }], sent: true };
    assert.deepEqual(replyRecipients(sent, '12345@qq.com', true), { to: sent.to, cc: [{ name: '', address: 'li@163.com' }] });
    assert.deepEqual(replyRecipients({ ...sent, sent: false }, '12345@qq.com', false).to, sent.from);
  });

  it('主题前缀不会越叠越多', () => {
    assert.equal(replySubject('Re: 回复：报价', true), '回复：报价');
    assert.equal(replySubject('Hello', false), 'Re: Hello');
    assert.equal(forwardSubject('转发：报价', true), '转发：报价');
    assert.equal(replySubject('转发：报价', true), '回复：转发：报价');
  });

  it('引用原文：QQ 样式的信头，时间按指定时区', () => {
    const { text, html } = withOriginal('好的', original, { chinese: true, timeZone: 'Asia/Shanghai', keepHtml: false });
    assert.match(text, /^好的\n\n\n-{18} 原始邮件 -{18}\n发件人: 张三 <zhang@qq\.com>\n发送时间: 2026年12月24日星期四 15:05\n/);
    assert.match(html, /&#60;含税&#62;/);
    const forwarded = withOriginal('请看', original, { chinese: true, timeZone: 'Asia/Shanghai', keepHtml: true });
    assert.match(forwarded.html, /<p>单价<\/p>/);
    assert.doesNotMatch(forwarded.html, /script|alert|<body|<title/i);
  });

  it('生成的原文能被标准解析器读懂；密送只留在草稿里', async () => {
    const message = {
      from: { name: '我', address: 'me@qq.com' },
      to: [{ name: '张三', address: 'zhang@qq.com' }],
      cc: [],
      bcc: [{ name: '', address: 'secret@qq.com' }],
      subject: '回复：报价',
      text: '你好\n第二行',
      html: textToHtml('你好\n第二行'),
      messageId: '<new@qq.com>',
      date: new Date('2026-12-25T00:00:00Z'),
      ...replyReferences(original),
      attachments: [{ filename: '合同 最终版.pdf', contentType: 'application/pdf', content: Buffer.from('%PDF') }],
    };
    const draft = await PostalMime.parse(await buildRaw(message, { keepBcc: true }));
    assert.equal(draft.subject, '回复：报价');
    assert.equal(draft.to?.[0]?.name, '张三');
    assert.equal(draft.bcc?.[0]?.address, 'secret@qq.com');
    assert.equal(draft.inReplyTo, '<m2@qq.com>');
    assert.equal(draft.attachments[0]?.filename, '合同 最终版.pdf');
    assert.equal(draft.text?.replace(/\r\n/g, '\n').trimEnd(), '你好\n第二行');
    const raw = await buildRaw(message, { keepBcc: false });
    assert.equal(parseHeaders(raw).has('bcc'), false);
    assert.equal(/(?<!\r)\n/.test(raw.toString('latin1')), false, '必须全部是 CRLF 换行');
  });
});
