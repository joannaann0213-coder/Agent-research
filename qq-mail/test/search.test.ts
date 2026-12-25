import assert from 'node:assert/strict';
import { after, before, beforeEach, describe, it } from 'node:test';
import { EMPTY_CRITERIA, expandOperators, parseTerms, searchMessages, type SearchCriteria, type SearchResult, toRange } from '../src/mail/search.ts';
import { startEnv, type TestEnv } from './support/env.ts';
import { sample } from './support/messages.ts';

let env: TestEnv;
const day = (n: number): Date => new Date(Date.UTC(2026, 0, 1, 4) + n * 86_400_000);

const search = (criteria: Partial<SearchCriteria>, options: { limit?: number; cursor?: string } = {}): Promise<SearchResult> =>
  env.pool.run(env.account, { readOnly: true }, (client) =>
    searchMessages(client, { criteria: { ...EMPTY_CRITERIA, ...criteria }, limit: options.limit ?? 20, cursor: options.cursor, timeZone: 'Asia/Shanghai' }),
  );
const subjects = (result: SearchResult): string[] => result.hits.map((hit) => hit.subject);

before(async () => {
  env = await startEnv();
  // 1200 封普通邮件，每天 4 封，共 300 天；夹着几封要找的
  for (let i = 0; i < 1200; i++) {
    const special: Record<number, Parameters<typeof sample>[0]> = {
      100: { from: '张三 <zhangsan@163.com>', subject: '年度报价单', charset: 'gbk', text: '单价见附件', attachments: [{ name: '报价单.xlsx', type: 'application/vnd.ms-excel', content: Buffer.from('x') }] },
      600: { from: '李四 <lisi@qq.com>', subject: '回复：合同', charset: 'gb18030', text: '编号 HT-2026-088 的合同已经盖章' },
      1190: { from: '张三 <zhangsan@163.com>', subject: '新的报价', html: '<style>p{color:red}</style><p>最新<b>报价</b>见内</p><div style="display:none">隐藏</div>', cc: '王五 <wangwu@qq.com>' },
    };
    await env.deliver('INBOX', sample({ from: `同事${i % 7} <c${i % 7}@corp.example>`, subject: `日报 ${i}`, text: `第 ${i} 份日报`, ...special[i] }), {
      date: day(i / 4),
      flags: i % 10 === 3 || i === 1190 ? [] : i === 600 ? ['\\Seen', '\\Flagged'] : ['\\Seen'],
    });
  }
  await env.deliver('Sent Messages', sample({ from: '测试用户 <tester@qq.com>', to: '张三 <zhangsan@163.com>', subject: '询价', text: '请报价' }), { date: day(24), flags: ['\\Seen'] });
  await env.direct.mailboxCreate('其他文件夹/工作');
  await env.deliver('其他文件夹/工作', sample({ from: '赵六 <zhaoliu@qq.com>', subject: '项目报价汇总', text: '见表' }), { date: day(200), flags: ['\\Seen'] });
  await env.deliver('Junk', sample({ from: 'x <x@spam.example>', subject: '低价报价', text: '广告' }), { date: day(299) });
});
after(() => env.stop());
beforeEach(() => {
  env.proxy.options.brokenDateSearch = false;
  env.proxy.commands.length = 0;
});

describe('搜索条件', () => {
  it('拆词、引号、Gmail 式写法', () => {
    assert.deepEqual(parseTerms('报价 “年度 合同” ABC'), ['报价', '年度 合同', 'abc']);
    const expanded = expandOperators({ ...EMPTY_CRITERIA, query: 'from:张三 报价 is:unread has:attachment after:2026/1/2 https://a.com' });
    assert.equal(expanded.query.replace(/\s+/g, ' '), '报价 https://a.com');
    assert.equal(expanded.from, '张三');
    assert.equal(expanded.unread, true);
    assert.equal(expanded.hasAttachment, true);
    assert.equal(expanded.after, '2026/1/2');
  });

  it('序号压缩成区间', () => {
    assert.equal(toRange([10, 9, 8, 5, 3, 2]), '2:3,5,8:10');
  });
});

describe('在模拟 QQ 的服务器上搜索', () => {
  it('不带条件时列出最新的邮件，只读打开、不会标成已读', async () => {
    const result = await search({}, { limit: 5 });
    assert.deepEqual(subjects(result), ['日报 1199', '日报 1198', '日报 1197', '日报 1196', '日报 1195']);
    assert.equal(result.hits[0]?.snippet, '第 1199 份日报');
    assert.equal(result.complete, false);
    assert.ok(env.proxy.commands.some((command) => command.startsWith('EXAMINE')));
    assert.ok(!env.proxy.commands.some((command) => /^SELECT|STORE|BODY\[/.test(command)), env.proxy.commands.join('\n'));
  });

  it('服务器文字搜索不可靠也能找对：GBK 主题、发件人名字、附件名', async () => {
    const result = await search({ query: '报价' });
    assert.deepEqual(subjects(result), ['新的报价', '年度报价单']);
    assert.equal(result.complete, true);
    assert.equal(result.hits[0]?.snippet, '最新报价见内');
    assert.equal(result.hits[0]?.unread, true);
    assert.deepEqual(result.hits[1]?.attachments, ['报价单.xlsx']);
    assert.deepEqual(subjects(await search({ from: '张三', subject: '年度' })), ['年度报价单']);
    assert.deepEqual(subjects(await search({ to: '王五' })), ['新的报价']);
    assert.deepEqual(subjects(await search({ query: '张三 -不存在' })), []);
  });

  it('搜正文：默认只看主题和收发件人，要求时才下载正文', async () => {
    assert.deepEqual(subjects(await search({ query: 'ht-2026-088' })), []);
    const result = await search({ query: 'ht-2026-088', searchBody: true, after: '2026-05-25', before: '2026-06-05' });
    assert.deepEqual(subjects(result), ['回复：合同']);
  });

  it('全部文件夹：按时间合并，包含已发送和自建文件夹，不含垃圾箱', async () => {
    const result = await search({ query: '报价', folder: 'all' });
    assert.deepEqual(subjects(result), ['新的报价', '项目报价汇总', '年度报价单']);
    assert.deepEqual(result.hits.map((hit) => hit.folder.label), ['收件箱', '工作', '收件箱']);
    assert.deepEqual(subjects(await search({ to: '张三', folder: '全部' })), ['询价']);
  });

  it('未读、星标、附件', async () => {
    const unread = await search({ unread: true }, { limit: 3 });
    assert.deepEqual(subjects(unread), ['日报 1193', '新的报价', '日报 1183']);
    assert.deepEqual(subjects(await search({ starred: true })), ['回复：合同']);
    assert.deepEqual(subjects(await search({ hasAttachment: true })), ['年度报价单']);
  });

  it('日期范围按用户时区；不用把整个邮箱翻一遍', async () => {
    const result = await search({ after: '2026-01-26', before: '2026-01-27' });
    // day(n) 是北京时间中午 12 点起每 6 小时一封，1 月 26 日这天有 12:00、18:00，以及 0:00、6:00
    assert.deepEqual(subjects(result), ['日报 101', '年度报价单', '日报 99', '日报 98']);
    assert.ok(result.scanned < 100, `翻了 ${result.scanned} 封`);
    assert.equal(result.complete, true);
  });

  it('日期搜索不可靠时结果仍然正确', async () => {
    env.proxy.options.brokenDateSearch = true;
    assert.deepEqual(subjects(await search({ after: '2026-01-26', before: '2026-01-27' })), ['日报 101', '年度报价单', '日报 99', '日报 98']);
  });

  it('用 cursor 继续往前翻，不重复不遗漏，中途有新邮件和删除也不乱', async () => {
    const seen: string[] = [];
    let result = await search({ from: 'c1@corp.example' }, { limit: 40 });
    seen.push(...subjects(result));
    const uid = await env.deliver('INBOX', sample({ from: '同事1 <c1@corp.example>', subject: '新到的' }), { date: day(400) });
    await env.direct.mailboxOpen('INBOX');
    const victims = await env.direct.fetchAll('1:20', { uid: true });
    await env.direct.messageDelete(victims.map((item) => item.uid).join(','), { uid: true });
    for (let i = 0; i < 20 && result.cursor; i++) {
      result = await search({}, { limit: 50, cursor: result.cursor });
      seen.push(...subjects(result));
    }
    const expected = Array.from({ length: 1200 }, (_, i) => 1199 - i).filter((i) => i % 7 === 1 && i >= 20 && ![100, 600, 1190].includes(i)).map((i) => `日报 ${i}`);
    assert.deepEqual(seen, expected);
    assert.equal(result.complete, true);
    await env.direct.messageDelete(String(uid), { uid: true });
  });

  it('文件夹名写错时列出现有的文件夹', async () => {
    await assert.rejects(search({ folder: '不存在' }), /没有叫「不存在」的文件夹。现有：收件箱、已发送、草稿箱、工作、垃圾箱、已删除/);
    assert.deepEqual(subjects(await search({ folder: '工作' })), ['项目报价汇总']);
    assert.deepEqual(subjects(await search({ folder: '已发送' })), ['询价']);
  });

  it('cursor 和日期写错时说明原因', async () => {
    await assert.rejects(search({}, { cursor: 'abc' }), /cursor 不对/);
    await assert.rejects(search({ after: '昨天' }), /开始日期「昨天」看不懂/);
    await assert.rejects(search({ after: '2026-02-01', before: '2026-01-01' }), /开始日期要早于结束日期/);
  });
});

describe('不会漏掉', () => {
  it('旧邮件后来才移进来、排在新邮件前面时，按日期也找得到', async () => {
    await env.direct.mailboxCreate('其他文件夹/归档');
    await env.deliver('其他文件夹/归档', sample({ from: 'x@corp.example', subject: '今年的发票', text: 'x' }), { date: day(290) });
    for (let i = 0; i < 210; i++) await env.deliver('其他文件夹/归档', sample({ from: 'x@corp.example', subject: `旧账 ${i}`, text: 'x' }), { date: day(i / 10) });
    const result = await search({ query: '发票', after: '2026-06-01', folder: '归档' });
    assert.deepEqual([subjects(result), result.complete], [['今年的发票'], true]);
    await env.direct.mailboxDelete('其他文件夹/归档');
  });

  it('时间用完时，已经开始看的这批正文也会看完', async (t) => {
    const real = Date.now;
    // 取到邮件结构后，假装已经过了 40 秒
    t.mock.method(Date, 'now', () => real() + (env.proxy.commands.some((command) => command.includes('BODYSTRUCTURE')) ? 40_000 : 0));
    assert.deepEqual(subjects(await search({ query: 'ht-2026-088', searchBody: true, after: '2026-05-25', before: '2026-06-05' })), ['回复：合同']);
  });
});

describe('连接', () => {
  it('连续操作共用一个连接；连接被服务器断开后自动重连', async () => {
    await search({}, { limit: 1 });
    const { logins } = env.proxy;
    await search({}, { limit: 1 });
    assert.equal(env.proxy.logins, logins);
    env.proxy.options.dropAfterCommands = 0;
    assert.equal((await search({}, { limit: 1 })).hits.length, 1);
    assert.equal(env.proxy.logins, logins + 1);
  });

  it('授权码错误时说清原因，并且短时间内不反复登录', async () => {
    const wrong = { ...env.account, authCode: 'wrongwrongwrong1' };
    const { logins } = env.proxy;
    for (let i = 0; i < 3; i++) {
      await assert.rejects(env.pool.run(wrong, { readOnly: true }, async () => 1), (error: Error & { code: string }) => {
        assert.equal(error.code, 'auth_failed');
        assert.match(error.message, /授权码不对或已经失效/);
        assert.ok(!error.message.includes('wrongwrong'));
        return true;
      });
    }
    assert.equal(env.proxy.logins, logins + 1);
  });

  it('同时发起多个操作时排队，不会开出很多连接', async () => {
    const { logins } = env.proxy;
    const results = await Promise.all(Array.from({ length: 6 }, () => search({}, { limit: 1 })));
    assert.ok(results.every((result) => result.hits.length === 1));
    assert.ok(env.proxy.logins - logins <= 1, `新登录了 ${env.proxy.logins - logins} 次`);
  });
});
