import assert from 'node:assert/strict';
import { after, before, beforeEach, describe, it } from 'node:test';
import type { ImapFlow } from 'imapflow';
import { loadMessage } from '../src/mail/read.ts';
import { EMPTY_CRITERIA, searchMessages, type SearchHit } from '../src/mail/search.ts';
import { rewriteHeaders, sendDraft, sendNew } from '../src/mail/send.ts';
import { verifySmtp } from '../src/mail/smtp.ts';
import { markMessages, moveMessages, saveDraft, updateDraft } from '../src/mail/write.ts';
import { headerAddresses, headerText, parseHeaders } from '../src/mime/headers.ts';
import { startEnv, type TestEnv } from './support/env.ts';
import { sample } from './support/messages.ts';

let env: TestEnv;
const at = (n: number): Date => new Date(Date.UTC(2026, 10, 1) + n * 3_600_000);
const run = <T>(action: (client: ImapFlow) => Promise<T>): Promise<T> => env.pool.run(env.account, { readOnly: false }, action);

async function find(subject: string, folder = 'all'): Promise<SearchHit> {
  const result = await env.pool.run(env.account, { readOnly: true }, (client) => searchMessages(client, { criteria: { ...EMPTY_CRITERIA, subject: `"${subject}"`, folder }, limit: 10, timeZone: 'Asia/Shanghai' }));
  const hit = result.hits.find((item) => item.subject === subject);
  assert.ok(hit, `没找到「${subject}」`);
  return hit;
}
const listed = async (folder: string): Promise<string[]> => {
  const result = await env.pool.run(env.account, { readOnly: true }, (client) => searchMessages(client, { criteria: { ...EMPTY_CRITERIA, folder }, limit: 50, timeZone: 'Asia/Shanghai' }));
  return result.hits.map((hit) => hit.subject);
};
const open = (id: string): ReturnType<typeof loadMessage> => env.pool.run(env.account, { readOnly: true }, (client) => loadMessage(client, id));
const addresses = (raw: Buffer, key: string): string[] => headerAddresses(parseHeaders(raw), key).map((item) => item.address);

before(async () => {
  env = await startEnv();
  await env.direct.mailboxCreate('其他文件夹/工作');
  await env.deliver('INBOX', sample({
    from: '老周 <zhou@163.com>', to: '测试用户 <tester@qq.com>, 小李 <li@corp.example>', cc: '王五 <wangwu@qq.com>', subject: '装修方案', html: '<p>方案<b>一</b></p>',
    messageId: '<z1@163.com>', attachments: [{ name: '图纸.pdf', type: 'application/pdf', content: Buffer.from('%PDF fake') }],
  }), { date: at(1) });
  for (let i = 0; i < 6; i++) await env.deliver('INBOX', sample({ from: '通知 <n@corp.example>', subject: `通知 ${i}`, text: '内容' }), { date: at(2 + i) });
});
after(() => env.stop());
beforeEach(() => {
  Object.assign(env.smtp, { autoSave: false, hangUpAfterData: false, rejectData: null, rejectRecipient: null });
  Object.assign(env.proxy.options, { refuseSentCopy: null, ignoreMoves: false, noMove: false });
  env.sent.length = 0;
});

describe('草稿', () => {
  it('新建草稿：不发送，密送也保留，能再读出来', async () => {
    const draft = await run((client) => saveDraft(client, env.account, { to: ['张三 <zhangsan@163.com>'], bcc: ['boss@corp.example'], subject: '下周安排', body: '你好，\n\n下周二见。' }));
    assert.ok(draft.id);
    const message = await open(draft.id);
    assert.equal(message.folder.label, '草稿箱');
    assert.equal(message.draft, true);
    assert.equal(message.subject, '下周安排');
    assert.equal(message.text, '你好，\n\n下周二见。');
    assert.deepEqual(message.to, [{ name: '张三', address: 'zhangsan@163.com' }]);
    assert.deepEqual(message.bcc.map((item) => item.address), ['boss@corp.example']);
    assert.deepEqual(message.from, [{ name: '测试用户', address: 'tester@qq.com' }]);
    assert.equal(env.sent.length, 0);
  });

  it('可以没有收件人和主题', async () => {
    const draft = await run((client) => saveDraft(client, env.account, { body: '先记一下' }));
    assert.equal((await open(draft.id!)).text, '先记一下');
  });

  it('回复全部：收件人、主题、引用关系和原文都补好，不包括自己', async () => {
    const { id } = await find('装修方案');
    const draft = await run((client) => saveDraft(client, env.account, { replyTo: id, replyAll: true, body: '同意' }));
    const message = await open(draft.id!);
    assert.equal(message.subject, '回复：装修方案');
    assert.deepEqual(message.to.map((item) => item.address), ['zhou@163.com', 'li@corp.example']);
    assert.deepEqual(message.cc.map((item) => item.address), ['wangwu@qq.com']);
    assert.deepEqual(message.inReplyTo, ['<z1@163.com>']);
    assert.deepEqual(message.references, ['<z1@163.com>']);
    assert.match(message.text, /^同意\n[\s\S]*原始邮件[\s\S]*方案一/);
  });

  it('转发：带上原来的附件和格式', async () => {
    const { id } = await find('装修方案');
    const draft = await run((client) => saveDraft(client, env.account, { forward: id, to: ['a@qq.com'], body: '请看' }));
    const message = await open(draft.id!);
    assert.equal(message.subject, '转发：装修方案');
    assert.deepEqual(message.attachments.map((item) => item.filename), ['图纸.pdf']);
    assert.deepEqual(message.references, []);
    assert.match(message.text, /^请看[\s\S]*老周[\s\S]*方案一/);
  });

  it('修改草稿：没写的部分不变，附件和引用的原文留着，旧版进「已删除」', async () => {
    const { id } = await find('装修方案');
    const first = await run((client) => saveDraft(client, env.account, { forward: id, to: ['a@qq.com'], bcc: ['b@qq.com'], body: '第一版的话' }));
    const second = await run((client) => updateDraft(client, env.account, first.id!, { body: '第二版的话' }));
    assert.equal(second.oldRemoved, true);
    const message = await open(second.id!);
    assert.equal(message.subject, '转发：装修方案');
    assert.deepEqual(message.to.map((item) => item.address), ['a@qq.com']);
    assert.deepEqual(message.bcc.map((item) => item.address), ['b@qq.com']);
    assert.deepEqual(message.attachments.map((item) => item.filename), ['图纸.pdf']);
    assert.match(message.text, /^第二版的话\n[\s\S]*原始邮件[\s\S]*方案一/);
    assert.ok(!message.text.includes('第一版'));
    assert.equal(message.text.match(/原始邮件/g)?.length, 1);
    await assert.rejects(open(first.id!), /找不到这封邮件/);
    assert.ok((await listed('已删除')).includes('转发：装修方案'));

    const third = await run((client) => updateDraft(client, env.account, second.id!, { subject: '新主题', to: ['c@qq.com'] }));
    const changed = await open(third.id!);
    assert.equal(changed.subject, '新主题');
    assert.deepEqual(changed.to.map((item) => item.address), ['c@qq.com']);
    assert.match(changed.text, /^第二版的话\n[\s\S]*方案一/);
  });

  it('修改回复草稿时保留引用关系', async () => {
    const { id } = await find('装修方案');
    const draft = await run((client) => saveDraft(client, env.account, { replyTo: id, body: '一' }));
    const next = await run((client) => updateDraft(client, env.account, draft.id!, { body: '二' }));
    const message = await open(next.id!);
    assert.deepEqual(message.inReplyTo, ['<z1@163.com>']);
    assert.match(message.text, /^二\n[\s\S]*方案一/);
  });

  it('拿普通邮件当草稿改会被拒绝', async () => {
    const { id } = await find('装修方案');
    await assert.rejects(run((client) => updateDraft(client, env.account, id, { body: 'x' })), /这个编号不是草稿/);
    await assert.rejects(run((client) => updateDraft(client, env.account, id, {})), /请写明要改什么/);
    assert.ok((await listed('inbox')).includes('装修方案'));
  });

  it('收件人写错时指出是哪一个', async () => {
    await assert.rejects(run((client) => saveDraft(client, env.account, { to: ['张三'], body: 'x' })), /收件人.*张三/);
  });
});

describe('整理', () => {
  it('标已读/未读、加星标，结果以服务器为准', async () => {
    const { id } = await find('通知 0');
    assert.deepEqual(await run((client) => markMessages(client, [id], { read: true, starred: true })), { changed: 1, missing: 0 });
    const hit = await find('通知 0');
    assert.equal(hit.unread, false);
    assert.equal(hit.starred, true);
    await run((client) => markMessages(client, [id], { read: false, starred: false }));
    assert.equal((await find('通知 0')).unread, true);
    await assert.rejects(run((client) => markMessages(client, [id], {})), /请指明要改什么/);
  });

  it('移动到自建文件夹，返回新编号', async () => {
    const ids = [(await find('通知 1')).id, (await find('通知 2')).id];
    const result = await run((client) => moveMessages(client, ids, '工作'));
    assert.equal(result.changed, 2);
    assert.equal(result.newIds.length, 2);
    assert.deepEqual((await listed('工作')).sort(), ['通知 1', '通知 2']);
    assert.match((await open(result.newIds[0]!)).subject, /^通知 [12]$/);
    await assert.rejects(run((client) => moveMessages(client, ids, '工作')), /这 2 封邮件都找不到了/);
    assert.equal((await run((client) => moveMessages(client, result.newIds, '工作'))).already, 2);
  });

  it('放进「已删除」，不会彻底删掉', async () => {
    const { id } = await find('通知 3');
    const result = await run((client) => moveMessages(client, [id], { role: 'trash' }));
    assert.equal(result.target.label, '已删除');
    assert.ok((await listed('已删除')).includes('通知 3'));
    assert.ok(!(await listed('inbox')).includes('通知 3'));
  });

  it('QQ 没有真的移动时如实说明，不谎报成功', async () => {
    env.proxy.options.ignoreMoves = true;
    const { id } = await find('通知 4');
    await assert.rejects(run((client) => moveMessages(client, [id], { role: 'trash' })), /没有执行移动.*禁止收信软件删信/);
    assert.ok((await listed('inbox')).includes('通知 4'));
  });

  it('服务器不支持直接移动时也不会误删别的邮件', async () => {
    env.proxy.options.noMove = true;
    env.proxy.dropAll();
    const { id } = await find('通知 4');
    const result = await run((client) => moveMessages(client, [id], '工作'));
    assert.equal(result.changed, 1);
    assert.ok((await listed('工作')).includes('通知 4'));
    env.proxy.dropAll();
  });

  it('一次处理太多会要求分批', async () => {
    const { id } = await find('通知 5');
    const [folder, validity] = id.split('.');
    await assert.rejects(run((client) => markMessages(client, Array.from({ length: 101 }, (_, i) => `${folder}.${validity}.${i + 1}`), { read: true })), /一次最多处理 100 封/);
  });
});

describe('发送', () => {
  it('发新邮件：对方看不到密送，「已发送」里有一份', async () => {
    const result = await sendNew(env.pool, env.account, { to: ['张三 <zhangsan@163.com>'], bcc: ['boss@corp.example'], subject: '报价', body: '见附件' });
    assert.equal(env.sent.length, 1);
    const [mail] = env.sent;
    assert.equal(mail?.from, 'tester@qq.com');
    assert.deepEqual(mail?.to, ['zhangsan@163.com', 'boss@corp.example']);
    assert.ok(!mail?.raw.toString().includes('boss@corp.example'));
    assert.equal(headerText(parseHeaders(mail!.raw), 'subject'), '报价');
    assert.equal(result.savedToSent, true);
    assert.deepEqual(await listed('已发送'), ['报价']);
  });

  it('QQ 自己已经存过时不会存两份', async () => {
    env.smtp.autoSave = true;
    env.proxy.options.refuseSentCopy = 'Mail has saved by smtp!';
    const result = await sendNew(env.pool, env.account, { to: ['a@qq.com'], subject: '只存一份', body: 'x' });
    assert.equal(result.savedToSent, true);
    assert.equal((await listed('已发送')).filter((subject) => subject === '只存一份').length, 1);
  });

  it('服务器说「Mail has saved by smtp!」时算成功', async () => {
    env.proxy.options.refuseSentCopy = 'Mail has saved by smtp!';
    const result = await sendNew(env.pool, env.account, { to: ['a@qq.com'], subject: '服务器稍后保存', body: 'x' });
    assert.equal(result.savedToSent, true);
    assert.equal(env.sent.length, 1);
  });

  it('回复后原邮件标上「已回复」', async () => {
    const { id } = await find('装修方案');
    await sendNew(env.pool, env.account, { replyTo: id, body: '好的' });
    assert.deepEqual(env.sent[0]?.to, ['zhou@163.com']);
    assert.equal((await find('装修方案', 'inbox')).answered, true);
  });

  it('传完内容后断线：不重发，说明情况', async () => {
    env.smtp.hangUpAfterData = true;
    await assert.rejects(sendNew(env.pool, env.account, { to: ['a@qq.com'], subject: '断线', body: 'x' }), (error: Error & { code: string }) => {
      assert.equal(error.code, 'send_unknown');
      assert.match(error.message, /不确定有没有发出去/);
      return true;
    });
    assert.equal(env.sent.length, 1);
  });

  it('收件人被拒、内容被拒时说清楚没有发出去', async () => {
    env.smtp.rejectRecipient = 'nobody@qq.com';
    await assert.rejects(sendNew(env.pool, env.account, { to: ['nobody@qq.com'], subject: 'x', body: 'x' }), /没有发出去：服务器不接受收件人「nobody@qq\.com」（.*Mailbox unavailable/);
    const partial = await sendNew(env.pool, env.account, { to: ['nobody@qq.com', 'a@qq.com'], subject: '部分成功', body: 'x' });
    assert.deepEqual(partial.rejected, ['nobody@qq.com']);
    assert.deepEqual(env.sent.pop()?.to, ['a@qq.com']);
    env.smtp.rejectData = 'Mail content denied';
    await assert.rejects(sendNew(env.pool, env.account, { to: ['a@qq.com'], subject: 'x', body: 'x' }), /没有发出去：QQ 邮箱拒绝了这封信（.*Mail content denied/);
    assert.equal(env.sent.length, 0);
  });

  it('没有收件人或主题时不发送', async () => {
    await assert.rejects(sendNew(env.pool, env.account, { subject: 'x', body: 'x' }), /还没有收件人/);
    await assert.rejects(sendNew(env.pool, env.account, { to: ['a@qq.com'], body: 'x' }), /还没有主题/);
  });

  it('发送草稿：密送收得到但别人看不到，发完草稿清掉', async () => {
    const draft = await run((client) => saveDraft(client, env.account, { to: ['a@qq.com'], bcc: ['b@qq.com'], subject: '草稿发送', body: '正文' }));
    const result = await sendDraft(env.pool, env.account, draft.id!);
    assert.deepEqual(env.sent[0]?.to, ['a@qq.com', 'b@qq.com']);
    assert.deepEqual(addresses(env.sent[0]!.raw, 'bcc'), []);
    assert.deepEqual(addresses(env.sent[0]!.raw, 'to'), ['a@qq.com']);
    assert.equal(result.draftRemoved, true);
    assert.ok(!(await listed('草稿箱')).includes('草稿发送'));
    assert.ok((await listed('已发送')).includes('草稿发送'));
    const { id } = await find('装修方案', 'inbox');
    await assert.rejects(sendDraft(env.pool, env.account, id), /这个编号不是草稿/);
    assert.equal(env.sent.length, 1);
  });

  it('「已发送」存不进去时，草稿移到「已删除」留底', async () => {
    const draft = await run((client) => saveDraft(client, env.account, { to: ['a@qq.com'], subject: '留个底稿', body: '正文' }));
    env.proxy.options.refuseSentCopy = 'APPEND disabled';
    const result = await sendDraft(env.pool, env.account, draft.id!);
    assert.equal(env.sent.length, 1);
    assert.deepEqual([result.savedToSent, result.draftRemoved], [false, true]);
    assert.ok(!(await listed('草稿箱')).includes('留个底稿'));
    assert.equal((await open((await find('留个底稿', '已删除')).id)).text, '正文');
  });

  it('授权码不对时登录发信服务器也会说明', async () => {
    await verifySmtp(env.pool, env.account);
    await assert.rejects(verifySmtp(env.pool, { ...env.account, authCode: 'wrongwrongwrong1' }), /授权码不对或已经失效/);
  });

  it('改信头不动正文', () => {
    const raw = Buffer.from('Bcc: a@b.c,\r\n d@e.f\r\nSubject: x\r\nDate: old\r\n\r\nBcc: 正文里的不动\r\n');
    assert.equal(rewriteHeaders(raw, { remove: ['bcc', 'date'], add: ['Date: new'] }).toString(), 'Subject: x\r\nDate: new\r\n\r\nBcc: 正文里的不动\r\n');
  });

  it('连续发太多会停下来', async () => {
    let sent = 0;
    await assert.rejects(async () => {
      for (; sent < 30; sent++) await sendNew(env.pool, { ...env.account }, { to: ['a@qq.com'], subject: `连发 ${sent}`, body: 'x' });
    }, /10 分钟内最多发 20 封/);
    assert.ok(sent < 20);
  });
});
