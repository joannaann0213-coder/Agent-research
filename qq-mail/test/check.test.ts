import assert from 'node:assert/strict';
import { after, afterEach, before, describe, it } from 'node:test';
import { Client } from '@modelcontextprotocol/sdk/client/index.js';
import { InMemoryTransport } from '@modelcontextprotocol/sdk/inMemory.js';
import { errorTag, MailError } from '../src/errors.ts';
import { checkConnection } from '../src/mail/check.ts';
import { type MailAccount, MailPool, toMailError } from '../src/mail/client.ts';
import { encodeId } from '../src/mail/ids.ts';
import { loadAttachment, loadMessage } from '../src/mail/read.ts';
import { createMailServer } from '../src/mcp/server.ts';
import { QQ } from '../src/providers.ts';
import { startEnv, type TestEnv } from './support/env.ts';
import { sample } from './support/messages.ts';

/** 第一次连上真正的 QQ 邮箱时，服务器的回答可能和预想的不一样。要么照常能用，要么说清楚，不能悄悄给出错的结果。 */

let env: TestEnv;
const closing: (() => Promise<void>)[] = [];

interface Reply {
  text: string;
  isError: boolean;
}

/** 每次都用新的连接池：登录失败的结果会被记住一会儿。 */
async function open(options: { account?: Partial<MailAccount>; organize?: boolean; send?: boolean; endpoints?: Partial<TestEnv['endpoints']> } = {}): Promise<(name: string, args?: Record<string, unknown>) => Promise<Reply>> {
  const pool = new MailPool({ provider: QQ, endpoints: { ...env.endpoints, ...options.endpoints }, tls: { ca: env.certs.ca } });
  const server = createMailServer({ pool, account: () => ({ ...env.account, ...options.account }), permissions: { organize: options.organize ?? true, send: options.send ?? false } });
  const client = new Client({ name: 'test', version: '1' });
  const [a, b] = InMemoryTransport.createLinkedPair();
  await Promise.all([server.connect(a), client.connect(b)]);
  closing.push(async () => {
    await client.close();
    await pool.close();
  });
  return async (name, args = {}) => {
    const result = await client.callTool({ name, arguments: args });
    return { text: (result.content as { text?: string }[]).map((item) => item.text ?? '').join('\n'), isError: result.isError === true };
  };
}

const withoutStructure = (line: string): string => line.replace(/BODYSTRUCTURE \(.*\)(?=\)$)/i, 'BODYSTRUCTURE NIL').replace(/BODYSTRUCTURE \(.*\)(?= BODY\[)/i, 'BODYSTRUCTURE NIL');
const daysAgo = (days: number): Date => new Date(Date.now() - days * 86_400_000);
const ids = (text: string): string[] => [...text.matchAll(/id: (\S+)/g)].map((match) => match[1]!);

before(async () => {
  env = await startEnv();
});
afterEach(async () => {
  Object.assign(env.proxy.options, { intercept: null, rewrite: null });
  await Promise.all(closing.splice(0).map((close) => close()));
});
after(async () => await env.stop());

describe('检查连接', () => {
  it('空邮箱也算连上', async () => {
    const { text, isError } = await (await open())('check_connection');
    assert.equal(isError, false);
    assert.equal(text, 'QQ 邮箱已经连上，可以正常使用。\n\n✓ 登录：tester@qq.com\n✓ 文件夹：收件箱、已发送、草稿箱、垃圾箱、已删除都在\n✓ 收件箱：现在是空的\n- 直接发信：没有开放，只能写草稿\n\n收件箱里看不到邮件。如果用户在 QQ 邮箱里还能看到更早的，那是因为 QQ 邮箱默认只给外部软件最近 30 天的邮件：到网页版 QQ 邮箱的 POP3/IMAP/SMTP 设置里，把「收取选项」改成「全部」。');
  });

  it('只开放了读信：不说能写草稿，也不因为没有草稿箱就说有问题', async () => {
    env.proxy.options.rewrite = (line) => (/^\* LIST/i.test(line) ? line.replace(/"?(?:Drafts|Deleted Messages)"?$/, '"&g0l6P3ux-"') : line);
    const { text } = await (await open({ organize: false }))('check_connection');
    assert.match(text, /^QQ 邮箱已经连上，可以正常使用。\n[\s\S]*\n- 写草稿、整理和发信：没有开放，只能读信\n/);
  });

  it('逐项通过；不显示邮件内容，不改动邮箱', async () => {
    for (const day of [20, 10, 1]) await env.deliver('INBOX', sample({ from: '老板 <boss@corp.example>', subject: `机密主题${day}`, html: `<p>机密正文${day}</p>` }), { date: daysAgo(day) });
    const { text } = await (await open({ send: true }))('check_connection');
    assert.match(text, /^QQ 邮箱已经连上，可以正常使用。\n/);
    assert.match(text, /✓ 收件箱：3 封，最新一封的时间是 \d{4}-\d\d-\d\d 周. \d\d:\d\d\n✓ 读信：最新的 3 封都能打开\n✓ 发信：能登录发信服务器（只是检查，没有发信）/);
    assert.match(text, /收件箱里最早的邮件是 \d{4}-\d\d-\d\d 的。.*最近 30 天.*「收取选项」改成「全部」/);
    assert.doesNotMatch(text, /机密|boss|给开发者看/);
    assert.equal(env.sent.length, 0);
    const status = await env.direct.status('INBOX', { unseen: true, messages: true });
    assert.ok(status);
    assert.deepEqual([status.messages, status.unseen], [3, 3]);
  });

  it('看得到一个月以前的邮件，就不提 30 天的限制', async () => {
    await env.deliver('INBOX', sample({ from: '旧 <old@corp.example>', subject: '旧邮件', text: '旧' }), { date: daysAgo(400) });
    const { text } = await (await open())('check_connection');
    assert.match(text, /^QQ 邮箱已经连上/);
    assert.doesNotMatch(text, /30 天/);
    // 旧邮件是后来移进来的，排在最前面，但不是最新的
    assert.match(text, new RegExp(`最新一封的时间是 ${new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Shanghai' }).format(daysAgo(1))}`));
  });

  it('授权码不对：说清楚原因和办法，不泄露授权码', async () => {
    const { text, isError } = await (await open({ account: { authCode: 'zzzzyyyyxxxxwwww' } }))('check_connection');
    assert.equal(isError, false);
    assert.match(text, /^QQ 邮箱没有连上。\n\n✗ 登录：登录 QQ 邮箱失败。常见原因：授权码不对或已经失效.*重新生成授权码/);
    assert.match(text, /给开发者看的信息（不含邮件内容和授权码）：qq-mail \d+\.\d+\.\d+，Node [\d.]+，\w+；登录：Error NO LOGIN [\w-]+\.m?js:\d+$/);
    assert.doesNotMatch(text, /zzzzyyyyxxxxwwww|文件夹：/);
  });

  it('网络不通、发信服务器连不上', async () => {
    assert.match((await (await open({ endpoints: { imapPort: 1 } }))('check_connection')).text, /^QQ 邮箱没有连上。\n\n✗ 登录：连不上邮件服务器（ECONNREFUSED）。请检查网络/);
    const { text } = await (await open({ send: true, endpoints: { smtpPort: 1 } }))('check_connection');
    assert.match(text, /^QQ 邮箱连上了，但有 1 项有问题。\n/);
    assert.match(text, /✓ 读信：[^\n]*\n✗ 发信：连不上发信服务器（\w+）。请检查网络，稍后再试。\n/);
    assert.doesNotMatch(text, /没有发出去/);
  });

  it('文件夹名字和预想的不一样时，说明哪些事做不了', async () => {
    env.proxy.options.rewrite = (line) => (/^\* LIST/i.test(line) ? line.replace(/"?Drafts"?$/, '"&g0l6P3ux-"') : line);
    assert.match((await (await open())('check_connection')).text, /✗ 文件夹：有的常用文件夹没找到，所以存不了草稿。\n✓ 收件箱/);
  });

  it('列得出邮件却打不开，不能说正常', async () => {
    env.proxy.options.intercept = { command: /^UID FETCH .*BODY\.PEEK\[[\d.]*\]/i, answer: 'OK done' };
    assert.match((await (await open())('check_connection')).text, /✗ 读信：邮件列得出来，但正文没有下载成功。/);
    env.proxy.options.intercept = { command: /^UID FETCH \d+ /i, answer: 'OK done' };
    assert.match((await (await open())('check_connection')).text, /✗ 读信：邮件列得出来，但一封也打不开。/);
    env.proxy.options.intercept = { command: /^FETCH/i, answer: 'OK done' };
    assert.match((await (await open())('check_connection')).text, /✗ 收件箱：一共 4 封，但最新的邮件里有 4 封没能读出来。/);
  });

  it('看不出邮件结构时，说明搜索会受影响', async () => {
    env.proxy.options.rewrite = withoutStructure;
    const { text } = await (await open())('check_connection');
    assert.match(text, /^QQ 邮箱连上了，但有 1 项有问题。\n/);
    assert.match(text, /✗ 搜索：看不出邮件里有没有附件，所以按附件或正文搜索会找不全。读信和下载附件不受影响。\n✓ 读信/);
  });

  it('服务器中途不回应：按时停下，已经查到的照样告诉用户', async () => {
    env.proxy.options.intercept = { command: /^(?:X?LIST|LSUB)/i, answer: '' };
    const pool = new MailPool({ provider: QQ, endpoints: env.endpoints, tls: { ca: env.certs.ca } });
    closing.push(async () => env.proxy.dropAll());
    const started = Date.now();
    const { steps, technical } = await checkConnection(pool, env.account, { organize: true, send: true, budgetMs: 1_500 });
    assert.ok(Date.now() - started < 3_000);
    assert.deepEqual(steps.map(({ label, ok }) => `${label} ${ok}`), ['登录 true', '文件夹 false']);
    assert.match(steps[1]!.detail, /^等了很久都没有回应，检查到这里就停了/);
    assert.match(technical, /服务器支持：.*IMAP4rev1.*；文件夹：MailError timeout/);
  });
});

describe('服务器回答得和预想不一样', () => {
  let attached = '';
  before(async () => {
    await env.deliver('INBOX', sample({ from: '供应商 <s@corp.example>', subject: '带附件的信', text: '正文在这里', attachments: [{ name: '清单.txt', type: 'text/plain', content: Buffer.from('附件里的字') }] }), { date: daysAgo(0) });
    attached = ids((await (await open())('search_messages', { query: '带附件的信' })).text)[0]!;
  });

  it('信头用不了时，不能说成「没有找到」', async () => {
    env.proxy.options.rewrite = (line) => line.replace(/BODY\[HEADER\.FIELDS \([^)]*\)\]/i, 'RFC822.HEADER');
    const call = await open();
    assert.match((await call('search_messages')).text, /没有找到邮件。不过有 5 封没能读出来，所以不能确定没有。可以再试一次，或用 check_connection 检查连接。$/);
    for (const name of ['get_message', 'get_thread']) {
      const { text, isError } = await call(name, { id: attached });
      assert.equal(isError, true);
      assert.match(text, /^这封邮件的主题和收发件人没能读出来，请再试一次。/);
    }
  });

  it('信头是空的或 NIL，也算没读出来', async () => {
    for (const value of ['NIL', '""']) {
      env.proxy.options.intercept = { command: /^FETCH/i, data: `* 5 FETCH (UID 5 FLAGS () BODY[HEADER.FIELDS (SUBJECT FROM)] ${value})`, answer: 'OK done' };
      assert.match((await (await open())('search_messages', { from: '供应商' })).text, /没有找到邮件。不过有 5 封没能读出来/, value);
    }
  });

  it('对话里「已发送」读不出来时，照常显示其余的，并提醒可能不全', async () => {
    await env.deliver('Sent Messages', sample({ from: env.account.address, to: 's@corp.example', subject: '回复：带附件的信', text: '收到' }));
    const inSent = (): boolean => /^(?:SELECT|EXAMINE) "?Sent Messages/i.test(env.proxy.commands.findLast((command) => /^(?:SELECT|EXAMINE)/i.test(command)) ?? '');
    env.proxy.options.rewrite = (line) => (inSent() ? line.replace(/BODY\[HEADER\.FIELDS \([^)]*\)\]/i, 'RFC822.HEADER') : line);
    const { text, isError } = await (await open())('get_thread', { id: attached });
    assert.equal(isError, false);
    assert.match(text, /共 1 封[\s\S]*正文在这里[\s\S]*「已发送」里有邮件没能读出来，往来邮件可能没有列全。$/);
    env.proxy.options.rewrite = null;
    assert.doesNotMatch((await (await open())('get_thread', { id: attached })).text, /没能读出来/);
  });

  it('有几封读不出来时，其余照常列出并说明', async () => {
    env.proxy.options.rewrite = (line) => (/^\* 2 FETCH/i.test(line) ? line.replace(/BODY\[HEADER\.FIELDS \([^)]*\)\]/i, 'RFC822.HEADER') : line);
    const { text } = await (await open())('search_messages');
    assert.equal(ids(text).length, 4);
    assert.match(text, /另有 1 封没能读出来（可能刚被移走或删除），没有算在内。/);
  });

  it('没有结构信息：正文和附件从原文里读，搜索如实说不确定', async () => {
    env.proxy.options.rewrite = withoutStructure;
    const call = await open();
    const message = await call('get_message', { id: attached });
    assert.match(message.text, /- 编号 raw-1：清单\.txt（15 字节）[\s\S]*正文在这里/);
    for (const attachment of [undefined, 'raw-1', '清单.txt']) assert.match((await call('get_attachment', { message_id: attached, attachment })).text, /附件里的字/, attachment);
    const wrong = await call('get_attachment', { message_id: attached, attachment: '别的.txt' });
    assert.match(wrong.text, /没有编号或文件名是「别的\.txt」的附件。这封邮件的附件：raw-1（清单\.txt）/);
    assert.match((await call('search_messages', { query: '带附件的信' })).text, /不确定有没有附件/);
    assert.match((await call('search_messages', { has_attachment: true })).text, /没有找到邮件。不过有 5 封没能读出来/);
    assert.match((await call('search_messages', { query: '正文在这里', search_body: true })).text, /没有找到邮件。不过有 \d 封没能读出来/);
  });

  it('正文没取到时，不能说成「没有正文」，也不拿去回复或转发', async () => {
    const uid = Number(attached.split('.').at(-1));
    for (const value of ['NIL', '""']) {
      env.proxy.options.intercept = { command: /^UID FETCH .*BODY\.PEEK\[[\d.]*\]/i, data: `* 5 FETCH (UID ${uid} BODY[1]<0> ${value} BODY[1.1]<0> ${value} BODY[] ${value})`, answer: 'OK done' };
      const empty = await (await open())('get_message', { id: attached });
      assert.match(empty.text, /正文没有下载成功，不代表是空的/, value);
    }
    env.proxy.options.intercept = { command: /^UID FETCH .*BODY\.PEEK\[[\d.]*\]/i, answer: 'OK done' };
    const call = await open();
    const message = await call('get_message', { id: attached });
    assert.match(message.text, /正文没有下载成功，不代表是空的/);
    assert.doesNotMatch(message.text, /（没有正文）/);
    assert.match((await call('search_messages', { query: '正文在这里', search_body: true })).text, /没有找到邮件。不过有 \d 封没能读出来/);
    const forward = await call('create_draft', { forward_message_id: attached, to: ['a@qq.com'], body: '请看' });
    assert.equal(forward.isError, true);
    assert.match(forward.text, /原邮件的内容没有下载成功，所以没有转发/);
    const reply = await call('create_draft', { reply_to_message_id: attached, body: '收到' });
    assert.match(reply.text, /原邮件的内容没有下载成功，所以没有写回复/);
    const drafts = await env.direct.status('Drafts', { messages: true });
    assert.equal(drafts && drafts.messages, 0);
  });

  it('正文只取到一部分时要说明，搜索也不说「没有」', async () => {
    const raw = ['From: a@corp.example', 'To: tester@qq.com', 'Subject: split mail', 'MIME-Version: 1.0', 'Content-Type: multipart/mixed; boundary=b', '', '--b', 'Content-Type: text/plain', '', 'part one', '--b', 'Content-Type: text/plain', '', 'part two', '--b--', ''].join('\r\n');
    await env.deliver('Junk', raw);
    const [id] = ids((await (await open())('search_messages', { query: 'split mail', folder: '垃圾箱' })).text);
    const uid = id!.split('.').at(-1);
    env.proxy.options.intercept = { command: /^UID FETCH .*BODY\.PEEK\[[\d.]*\]/i, data: `* 1 FETCH (UID ${uid} BODY[1]<0> "part one" BODY[2]<0> "" BODY[] NIL)`, answer: 'OK done' };
    const call = await open();
    for (const name of ['get_message', 'get_thread']) assert.match((await call(name, { id })).text, /part one[\s\S]*正文只下载到一部分/, name);
    const search = async (query: string): Promise<string> => (await call('search_messages', { query, search_body: true, folder: '垃圾箱' })).text;
    assert.match(await search('part two'), /没有找到邮件。不过有 1 封没能读出来/);
    assert.match(await search('part one'), /：1 封/);
    env.proxy.options.intercept = null;
    assert.doesNotMatch((await (await open())('get_message', { id })).text, /只下载到一部分/);
  });

  it('正文没取到、改读原文时，附件照样能下载和转发', async () => {
    env.proxy.options.intercept = { command: /^UID FETCH .*BODY\.PEEK\[1[\d.]*\]/i, answer: 'OK done' };
    const call = await open();
    const message = await call('get_message', { id: attached });
    assert.match(message.text, /- 编号 2：清单\.txt[\s\S]*正文在这里/);
    assert.doesNotMatch(message.text, /没有下载成功|只下载到一部分/);
    assert.match((await call('get_attachment', { message_id: attached, attachment: '2' })).text, /附件里的字/);
    const draft = await call('create_draft', { forward_message_id: attached, to: ['a@qq.com'], body: '请看' });
    assert.match(draft.text, /已存进 tester@qq\.com 的草稿箱[\s\S]*附件：清单\.txt/);
    await call('trash_messages', { ids: [/草稿 id: (\S+)/.exec(draft.text)![1]!] });
  });

  it('网页版没有可见文字、纯文字版又没取到时，也不能说「没有正文」', async () => {
    await env.deliver('Junk', sample({ from: 'x@corp.example', subject: '只有纯文字', text: '真正的内容', html: '<p style="display:none">藏起来的字</p>' }));
    const [id] = ids((await (await open())('search_messages', { query: '只有纯文字', folder: '垃圾箱' })).text);
    const plainPart = /^UID FETCH .*BODY\.PEEK\[1(?:\.1)?\]/i;
    env.proxy.options.intercept = { command: plainPart, answer: 'OK done' };
    assert.match((await (await open())('get_message', { id })).text, /真正的内容/);
    assert.ok(env.proxy.commands.slice(-6).some((command) => plainPart.test(command)));
  });

  it('草稿内容没取到时不发出', async () => {
    const call = await open({ send: true });
    const draft = /草稿 id: (\S+)/.exec((await call('create_draft', { to: ['a@qq.com'], subject: '待发', body: '内容' })).text)![1]!;
    env.proxy.options.intercept = { command: /^UID FETCH .*BODY\.PEEK\[\]/i, data: `* 1 FETCH (UID ${draft.split('.').at(-1)} BODY[] "")`, answer: 'OK done' };
    assert.match((await call('send_draft', { draft_id: draft })).text, /^这封草稿的内容没有下载成功，所以没有发出。请再试一次。$/);
    assert.equal(env.sent.length, 0);
  });

  it('整封原文太大、只下载了一部分时，附件不能当成完整的', async () => {
    const source = Buffer.concat([Buffer.from('Subject: big\r\nMIME-Version: 1.0\r\nContent-Type: multipart/mixed; boundary=x\r\n\r\n--x\r\n\r\nhello\r\n--x\r\nContent-Type: application/zip; name=big.zip\r\nContent-Transfer-Encoding: base64\r\n\r\n'), Buffer.alloc(25_000_000, 'QUJD')]);
    const client = {
      usable: true,
      capabilities: new Map(),
      mailboxOpen: async () => ({ path: 'INBOX', exists: 1, uidValidity: 9n }),
      list: async () => [{ path: 'INBOX', name: 'INBOX', flags: new Set() }],
      fetchOne: async (_range: string, query: { source?: unknown }) => ({ seq: 1, uid: 1, headers: Buffer.from('Subject: big\r\n\r\n'), ...(query.source ? { source: source.subarray(0, 25_000_000) } : {}) }),
    } as unknown as Parameters<typeof loadAttachment>[0];
    const id = encodeId({ folder: 'INBOX', uidValidity: '9', uid: 1 }, { provider: QQ, address: '' });
    const message = await loadMessage(client, id);
    assert.deepEqual([message.text, message.cut, message.missing, message.attachments[0]?.filename], ['hello', true, false, 'big.zip']);
    for (const wanted of [undefined, 'big.zip', 'raw-1']) await assert.rejects(loadAttachment(client, id, wanted, 60_000_000), /这封邮件太大，附件没法完整下载/);
  });

  it('不报 UIDVALIDITY 也能读信和整理', async () => {
    env.proxy.options.rewrite = (line) => (/^\* OK \[UIDVALIDITY/i.test(line) ? '* OK ready' : line);
    const call = await open();
    const [id] = ids((await call('search_messages', { query: '带附件的信' })).text);
    assert.match((await call('get_message', { id })).text, /正文在这里/);
    assert.match((await call('mark_messages', { ids: [id], starred: true })).text, /已把 1 封邮件加上星标/);
    // 存草稿和移动时，编号是服务器另外报的，也要能接着用
    const draft = /草稿 id: (\S+)/.exec((await call('create_draft', { to: ['a@qq.com'], subject: '新草稿', body: '第一版' })).text)![1]!;
    assert.match((await call('get_message', { id: draft })).text, /第一版/);
    assert.match((await call('update_draft', { draft_id: draft, body: '第二版' })).text, /草稿已修改/);
    // 没法核对编号时，读可以，删不行：编号可能已经指着别的信
    assert.match((await call('trash_messages', { ids: [draft] })).text, /编号已经变化，这个 id 失效了/);
    const moved = /新 id：\n(\S+)/.exec((await call('move_messages', { ids: [id], folder: '垃圾箱' })).text)![1]!;
    assert.match((await call('get_message', { id: moved })).text, /正文在这里/);
  });

  it('拒绝时给出服务器的原话；没说原因就给代号', async () => {
    env.proxy.options.intercept = { command: /^(?:SELECT|EXAMINE)/i, answer: 'NO system busy' };
    assert.match((await (await open())('search_messages')).text, /^邮件服务器没有完成这个操作：system busy$/);
    env.proxy.options.intercept = { command: /^(?:SELECT|EXAMINE)/i, answer: 'NO' };
    assert.match((await (await open())('search_messages')).text, /^这个操作没有完成，请再试一次。如果一直这样，请把这个代号告诉开发者：\d+\.\d+\.\d+ Error NO EXAMINE [\w-]+\.m?js:\d+$/);
  });
});

describe('错误代号', () => {
  it('只有类型、命令和位置，不带内容、授权码和本机路径', () => {
    const broken = new TypeError('秘密内容 abcdefghijklmnop');
    assert.match(errorTag(broken), /^TypeError check\.test\.ts:\d+$/);
    const refused = Object.assign(new Error('Command failed'), { responseStatus: 'NO', executedCommand: '7 LOGIN "tester@qq.com" "abcdefghijklmnop"' });
    assert.match(errorTag(refused), /^Error NO LOGIN check\.test\.ts:\d+$/);
    assert.match(errorTag(toMailError(broken)), /^TypeError check\.test\.ts:\d+$/);
    assert.match(errorTag(new MailError('not_found', '找不到')), /^MailError not_found check\.test\.ts:\d+$/);
    assert.equal(toMailError({ responseText: 'Sorry no permission', response: '7 NO Sorry no permission' }).message, '邮件服务器没有完成这个操作：Sorry no permission');
    assert.equal(toMailError({ response: '7 NO There no such mailbox' }).message, '邮件服务器没有完成这个操作：There no such mailbox');
    assert.equal(errorTag(null), '未知');
    assert.equal(errorTag('字符串'), '未知');
    assert.equal(errorTag({ name: 'A\r\nB', code: 'x'.repeat(200) }).length, 81);
  });
});
