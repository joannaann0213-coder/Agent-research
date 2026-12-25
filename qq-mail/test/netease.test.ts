import assert from 'node:assert/strict';
import { type AddressInfo, createServer, type Server, type Socket } from 'node:net';
import { after, afterEach, before, beforeEach, describe, it, type TestContext } from 'node:test';
import { createServer as createTlsServer } from 'node:tls';
import { Client } from '@modelcontextprotocol/sdk/client/index.js';
import { InMemoryTransport } from '@modelcontextprotocol/sdk/inMemory.js';
import type { ImapFlow } from 'imapflow';
import { parseAddress, parseAuthCode } from '../src/auth/account.ts';
import { Reachability } from '../src/http/reachability.ts';
import { checkConnection } from '../src/mail/check.ts';
import { type MailAccount, MailPool } from '../src/mail/client.ts';
import { listFolders, resolveFolder } from '../src/mail/folders.ts';
import { decodeId, encodeId } from '../src/mail/ids.ts';
import { loadAttachment, loadMessage } from '../src/mail/read.ts';
import { EMPTY_CRITERIA, type SearchCriteria, searchMessages, type SearchResult } from '../src/mail/search.ts';
import { sendDraft, sendNew } from '../src/mail/send.ts';
import { verifySmtp } from '../src/mail/smtp.ts';
import { loadThread } from '../src/mail/thread.ts';
import { markMessages, moveMessages, saveDraft, updateDraft } from '../src/mail/write.ts';
import { createMailServer } from '../src/mcp/server.ts';
import { NETEASE, type Provider, QQ } from '../src/providers.ts';
import { SECOND_CODE, SECOND_USER_163 } from './support/dovecot.ts';
import { startEnv, type TestEnv } from './support/env.ts';
import { NETEASE_SERVER } from './support/flavours.ts';
import { sample } from './support/messages.ts';

/** 163 邮箱和 QQ 邮箱不一样的地方。服务器的回答照着真实记录写在 support/flavours.ts 里。 */

let env: TestEnv;
/** 发信后不用真的等那么久。 */
let pool: MailPool;
const quick: Provider = { ...NETEASE, sentCopyWaits: [50, 100, 200] };
const zone = 'Asia/Shanghai';
const at = (n: number): Date => new Date(Date.UTC(2026, 10, 1) + n * 3_600_000);
const run = <T>(action: (client: ImapFlow) => Promise<T>): Promise<T> => pool.run(env.account, { readOnly: false }, action);
const search = (criteria: Partial<SearchCriteria>): Promise<SearchResult> => run((client) => searchMessages(client, { criteria: { ...EMPTY_CRITERIA, ...criteria }, limit: 50, timeZone: zone }));
const subjects = async (criteria: Partial<SearchCriteria>): Promise<string[]> => (await search(criteria)).hits.map((hit) => hit.subject);
const idOf = async (subject: string, folder = 'all'): Promise<string> => {
  const hit = (await search({ subject: `"${subject}"`, folder })).hits.find((item) => item.subject === subject);
  assert.ok(hit, `没找到「${subject}」`);
  return hit.id;
};
const mail = (subject: string, more: Partial<Parameters<typeof sample>[0]> = {}): Buffer => sample({ from: '老周 <zhou@163.com>', to: '我 <tester@163.com>', subject, text: '内容', ...more });

before(async () => {
  env = await startEnv(NETEASE_SERVER);
  pool = new MailPool({ provider: quick, endpoints: env.endpoints, tls: { ca: env.certs.ca } });
});
after(async () => {
  await pool.close();
  await env.stop();
});
beforeEach(() => {
  Object.assign(env.smtp, { autoSave: false, autoSaveDelayMs: 0, replaceMessageId: false, rejectData: null });
  env.sent.length = 0;
});
afterEach(() => void Object.assign(env.proxy.options, { intercept: null, rewrite: null }));

describe('163：地址和授权码', () => {
  it('只写 @ 前面的名字也行；大小写和空格都收拾好', () => {
    assert.equal(parseAddress(' Zhang_San ', NETEASE), 'zhang_san@163.com');
    assert.equal(parseAddress('13800138000', NETEASE), '13800138000@163.com');
    for (const address of ['a.b-c@163.com', 'someone@126.com', 'someone@yeah.net']) assert.equal(parseAddress(address.toUpperCase(), NETEASE), address);
    assert.throws(() => parseAddress('', NETEASE), /请填写 163 邮箱地址。/);
    assert.throws(() => parseAddress('张三@163.com', NETEASE), /应该像 name@163\.com 这样/);
  });

  it('填成别家的地址时说清楚', () => {
    assert.throws(() => parseAddress('12345678@qq.com', NETEASE), /这是 QQ 邮箱的地址，这里只能连接 163 邮箱。/);
    assert.throws(() => parseAddress('someone@126.com', QQ), /这是 163 邮箱的地址，这里只能连接 QQ 邮箱。/);
    for (const address of ['a@gmail.com', 'a@vip.163.com', 'a@163.com.evil.example', 'a@constructor']) assert.throws(() => parseAddress(address, NETEASE), /只能连接网易的个人邮箱/);
  });

  it('授权码区分大小写，原样保留', () => {
    assert.equal(parseAuthCode(' JxKp Tq3v WnZb 7RmC\n', NETEASE), 'JxKpTq3vWnZb7RmC');
    assert.throws(() => parseAuthCode('my password!', NETEASE), /在 163 邮箱设置里生成，不是邮箱密码/);
  });

  it('授权码只会发给官方服务器', () => {
    const official = new MailPool({ provider: NETEASE });
    const hosts = (address: string): string[] => {
      const { imapHost, imapPort, smtpHost, smtpPort } = official.endpoints(address);
      return [`${imapHost}:${imapPort}`, `${smtpHost}:${smtpPort}`];
    };
    assert.deepEqual(hosts('a@163.com'), ['imap.163.com:993', 'smtp.163.com:465']);
    assert.deepEqual(hosts('a@126.com'), ['imap.126.com:993', 'smtp.126.com:465']);
    assert.deepEqual(hosts('a@yeah.net'), ['imap.yeah.net:993', 'smtp.yeah.net:465']);
    for (const address of ['a@qq.com', 'a@evil.example', 'a@constructor', 'a']) assert.throws(() => official.endpoints(address), /只能连接网易的个人邮箱/);
  });
});

describe('163：登录', () => {
  it('登录以后先报上名字，再打开文件夹；不发它不认识的命令', async () => {
    env.proxy.commands.length = 0;
    const fresh = new MailPool({ provider: NETEASE, endpoints: env.endpoints, tls: { ca: env.certs.ca } });
    await fresh.verify(env.account);
    const { commands } = env.proxy;
    const login = commands.indexOf('LOGIN ***');
    const id = commands.findIndex((command, index) => index > login && command.startsWith('ID '));
    const open = commands.findIndex((command) => /^(?:SELECT|EXAMINE)/.test(command));
    assert.ok(login >= 0 && login < id && id < open, commands.join('\n'));
    assert.match(commands[id]!, /^ID \("name" "163-mail" "version" "[\d.]+"\)$/);
    assert.match(commands[open]!, /^EXAMINE INBOX$/);
    assert.ok(!commands.some((command) => /^(?:NAMESPACE|ENABLE|IDLE|COMPRESS|XLIST|AUTHENTICATE|STARTTLS)\b/.test(command)), commands.join('\n'));
  });

  it('能登录却不让看信时，说明要去确认登录安全', async () => {
    env.proxy.options.intercept = { command: /^(?:SELECT|EXAMINE)/i, answer: 'NO EXAMINE Unsafe Login. Please contact kefu@188.com for help' };
    const fresh = new MailPool({ provider: NETEASE, endpoints: env.endpoints, tls: { ca: env.certs.ca } });
    await assert.rejects(fresh.verify(env.account), /163 邮箱觉得这次登录不安全，没有放行。.*有没有安全提醒.*Unsafe Login/);
    await assert.rejects(fresh.run(env.account, { readOnly: true }, (client) => searchMessages(client, { criteria: EMPTY_CRITERIA, limit: 5, timeZone: zone })), /163 邮箱觉得这次登录不安全/);
    await fresh.close();
  });

  it('授权码不对时，收信和发信都说明去 163 的哪里检查', async () => {
    const wrong = { ...env.account, authCode: 'wrongwrongwrong1' };
    for (const attempt of [() => pool.verify(wrong), () => verifySmtp(pool, wrong)]) {
      await assert.rejects(attempt, (error: Error) => {
        assert.match(error.message, /^登录 163 邮箱失败。常见原因：授权码不对.*过期.*「设置 → POP3\/SMTP\/IMAP」/);
        assert.doesNotMatch(error.message, /QQ|wrongwrong/);
        return true;
      });
    }
  });
});

describe('163：查信和读信', () => {
  before(async () => {
    await env.direct.mailboxCreate('工作');
    // 用户自建的英文文件夹，不能抢了「已发送」「草稿箱」的位置
    for (const name of ['Sent', 'Drafts', 'Junk']) await env.direct.mailboxCreate(name);
    await env.deliver('INBOX', mail('装修方案', { html: '<p>方案<b>一</b></p>', messageId: '<z1@163.com>', attachments: [{ name: '图纸.pdf', type: 'application/pdf', content: Buffer.from('%PDF fake') }] }), { date: at(1) });
    await env.deliver('INBOX', mail('开会通知', { text: '周三下午三点，三楼会议室' }), { date: at(2), flags: ['\\Seen'] });
    await env.deliver('INBOX', mail('账单', { charset: 'gb18030', text: '本月应还 1,024 元' }), { date: at(3), flags: ['\\Flagged'] });
    await env.deliver('已发送', sample({ from: '我 <tester@163.com>', to: '老周 <zhou@163.com>', subject: 'Re: 装修方案', text: '方案可以', messageId: '<m1@163.com>', inReplyTo: '<z1@163.com>', references: '<z1@163.com>' }), { date: at(4), flags: ['\\Seen'] });
    await env.deliver('垃圾邮件', mail('中奖了'), { date: at(5) });
    await env.deliver('广告邮件', mail('双十二大促'), { date: at(6) });
  });

  it('认得 163 的文件夹，名字和网页版一样', async () => {
    const folders = await run((client) => listFolders(client, { refresh: true }));
    assert.deepEqual(folders.filter((folder) => folder.role).map(({ role, label, path }) => `${role} ${label} ${path}`), ['inbox 收件箱 INBOX', 'sent 已发送 已发送', 'drafts 草稿箱 草稿箱', 'junk 垃圾邮件 垃圾邮件', 'trash 已删除 已删除']);
    for (const [name, path] of [['垃圾箱', '垃圾邮件'], ['发件箱', '已发送'], ['草稿', '草稿箱'], ['回收站', '已删除'], ['广告邮件', '广告邮件'], ['sent', '已发送'], ['Sent', 'Sent']] as const) {
      assert.equal((await run((client) => resolveFolder(client, name))).path, path, name);
    }
  });

  it('文件夹名字换成别的样子时，按服务器标注的用途认', async () => {
    env.proxy.options.rewrite = (line) => (/^\* LIST/i.test(line) ? line.replace('"&g0l6P3ux-"', '"Entw&APw-rfe"') : line);
    const drafts = (await run((client) => listFolders(client, { refresh: true }))).find((folder) => folder.role === 'drafts');
    assert.deepEqual([drafts?.path, drafts?.label], ['Entwürfe', '草稿箱']);
    env.proxy.options.rewrite = null;
    await run((client) => listFolders(client, { refresh: true }));
  });

  it('服务器自己的搜索什么都找不到，也照样能查', async () => {
    assert.deepEqual(await subjects({ query: '装修' }), ['装修方案']);
    assert.deepEqual(await subjects({ query: '会议室', searchBody: true }), ['开会通知']);
    assert.deepEqual(await subjects({ from: '老周', after: '2026-11-01' }), ['账单', '开会通知', '装修方案']);
    assert.deepEqual(await subjects({ unread: true }), ['账单', '装修方案']);
    assert.deepEqual(await subjects({ starred: true }), ['账单']);
    assert.deepEqual(await subjects({ hasAttachment: true }), ['装修方案']);
    // 全部文件夹：带上广告邮件，不带垃圾邮件
    assert.deepEqual(await subjects({ folder: 'all' }), ['双十二大促', 'Re: 装修方案', '账单', '开会通知', '装修方案']);
  });

  it('读信、看往来对话、读附件', async () => {
    const id = await idOf('装修方案');
    const message = await run((client) => loadMessage(client, id));
    assert.deepEqual([message.text, message.unread, message.attachments.map((item) => item.filename)], ['方案一', true, ['图纸.pdf']]);
    assert.equal((await run(async (client) => loadMessage(client, await idOf('账单')))).text, '本月应还 1,024 元');
    const thread = await run((client) => loadThread(client, id, { self: env.account.address }));
    assert.deepEqual(thread.messages.map((item) => `${item.folder.label} ${item.text}`), ['收件箱 方案一', '已发送 方案可以']);
    assert.equal((await run((client) => loadAttachment(client, id, undefined))).content.toString(), '%PDF fake');
    // 看过以后还是未读
    assert.deepEqual(await subjects({ unread: true }), ['账单', '装修方案']);
  });

  it('列出每个文件夹的邮件数', async () => {
    const server = createMailServer({ pool, account: () => env.account, permissions: { organize: true, send: false } });
    const client = new Client({ name: 'test', version: '1' });
    const [a, b] = InMemoryTransport.createLinkedPair();
    await Promise.all([server.connect(a), client.connect(b)]);
    assert.deepEqual([client.getServerVersion()?.name, client.getServerVersion()?.title], ['163-mail', '163 邮箱']);
    assert.match(client.getInstructions() ?? '', /^读写用户自己的 163 邮箱（tester@163\.com）。/);
    const { tools } = await client.listTools();
    for (const { name, title, description } of tools) assert.doesNotMatch(`${title} ${description}`, /QQ/, name);
    for (const name of ['search_messages', 'check_connection', 'create_draft']) assert.match(tools.find((tool) => tool.name === name)?.description ?? '', /163 邮箱（tester@163\.com）/, name);
    const result = await client.callTool({ name: 'list_folders', arguments: {} });
    const text = (result.content as { text: string }[])[0]!.text;
    assert.match(text, /^邮箱：tester@163\.com\n/);
    assert.match(text, /- 收件箱：3 封，未读 2 封\n- 已发送：1 封，未读 0 封\n- 草稿箱：0 封，未读 0 封\n/);
    assert.match(text, /- 垃圾邮件：1 封，未读 1 封/);
    const missing = await client.callTool({ name: 'search_messages', arguments: { query: '绝对没有' } });
    assert.match((missing.content as { text: string }[])[0]!.text, /163 邮箱默认只让外部软件看到最近 30 天的邮件。.*网页版 163 邮箱的 POP3\/SMTP\/IMAP 设置里，把收取范围改成「收取全部邮件」。$/);
    await client.close();
  });

  it('检查连接：每一项都通过，不说 QQ', async () => {
    const check = await checkConnection(pool, env.account, { organize: true, send: true });
    assert.deepEqual(check.steps.map(({ label, ok }) => `${label} ${ok}`), ['登录 true', '文件夹 true', '收件箱 true', '读信 true', '发信 true']);
    assert.match(check.steps[1]!.detail, /^收件箱、已发送、草稿箱、垃圾邮件、已删除都在，另外还有 6 个文件夹$/);
  });
});

/** 163 会给出不合规范的结构信息。都是真实见过的写法。 */
describe('163：结构信息写得不标准', () => {
  const structure = (text: string) => (line: string): string => line.replace(/BODYSTRUCTURE \(.*\)(?=(?: UID \d+)?\)$| BODY\[)/i, `BODYSTRUCTURE ${text}`);
  const attachments = [{ name: '图纸.pdf', type: 'application/pdf', content: Buffer.from('%PDF fake') }];
  let id = '';
  before(async () => {
    await env.deliver('INBOX', mail('结构不标准', { text: '正文在这里', attachments }), { date: at(10) });
    id = await idOf('结构不标准');
  });

  for (const [name, text] of [
    ['一个部分都没有', '( "mixed" NIL NIL NIL)'],
    ['一个部分都没有，也没有多出来的空格', '("mixed" NIL NIL NIL)'],
    ['说明文字里有没写对的引号', '(("text" "plain" ("charset" "utf-8") NIL "a "quoted" note" "base64" 24 1 NIL NIL NIL)("application" "pdf" NIL NIL NIL "base64" 12 NIL NIL NIL) "mixed" NIL NIL NIL)'],
  ] as const) {
    it(`${name}：改读整封原文，正文和附件都在，不会多出假附件`, async () => {
      env.proxy.options.rewrite = structure(text);
      const message = await run((client) => loadMessage(client, id));
      assert.deepEqual([message.text, message.missing], ['正文在这里', false]);
      assert.deepEqual(message.attachments.map((item) => item.filename), ['图纸.pdf']);
      const file = await run((client) => loadAttachment(client, id, undefined));
      assert.deepEqual([file.filename, file.content.toString()], ['图纸.pdf', '%PDF fake']);
      const { hits } = await search({ subject: '结构不标准' });
      assert.deepEqual(hits.map((hit) => hit.attachments), [null], '列表里不能说成「没有附件」');
      const thread = await run((client) => loadThread(client, id, { self: env.account.address }));
      assert.deepEqual(thread.messages.map((item) => item.text), ['正文在这里']);
    });
  }

  it('其中一层是空的：只忽略那一层', async () => {
    env.proxy.options.rewrite = structure('(("text" "plain" ("charset" "utf-8") NIL NIL "base64" 24 1 NIL NIL NIL)( "alternative" NIL NIL NIL)("application" "pdf" ("name" "a.pdf") NIL NIL "base64" 14 NIL ("attachment" ("filename" "a.pdf")) NIL) "mixed" NIL NIL NIL)');
    const message = await run((client) => loadMessage(client, id));
    assert.equal(message.text, '正文在这里');
    assert.deepEqual(message.attachments.map((item) => item.filename), ['a.pdf']);
  });

  it('附件名是空的：照样列得出来', async () => {
    env.proxy.options.rewrite = structure('(("text" "plain" ("charset" "utf-8") NIL NIL "base64" 24 1 NIL NIL NIL)("image" "png" NIL NIL NIL "base64" 14 NIL ("inline" ("filename" NIL)) NIL) "mixed" NIL NIL NIL)');
    const message = await run((client) => loadMessage(client, id));
    assert.deepEqual([message.text, message.attachments.map((item) => item.filename)], ['正文在这里', ['图片.png']]);
  });

  it('信真的不在了，还是说找不到', async () => {
    const uid = await env.deliver('INBOX', mail('马上删掉'), { date: at(11) });
    const gone = await idOf('马上删掉');
    await env.direct.mailboxOpen('INBOX');
    await env.direct.messageDelete(String(uid), { uid: true });
    await env.direct.mailboxClose();
    await assert.rejects(run((client) => loadMessage(client, gone)), /找不到这封邮件/);
    await assert.rejects(run((client) => loadAttachment(client, gone, undefined)), /找不到这封邮件/);
  });
});

describe('163：写草稿和整理', () => {
  it('草稿：新建、修改，旧的那版在「已删除」', async () => {
    const draft = await run((client) => saveDraft(client, env.account, { to: ['张三 <zhangsan@163.com>'], subject: '周末安排', body: '周六见' }));
    assert.ok(draft.id);
    const changed = await run((client) => updateDraft(client, env.account, draft.id!, { body: '改到周日' }));
    assert.equal(changed.oldRemoved, true);
    const saved = await run((client) => loadMessage(client, changed.id!));
    assert.deepEqual([saved.folder.label, saved.draft, saved.text, saved.from[0]?.address], ['草稿箱', true, '改到周日', 'tester@163.com']);
    assert.equal((await subjects({ folder: '草稿箱' })).filter((subject) => subject === '周末安排').length, 1);
    assert.ok((await subjects({ folder: '已删除' })).includes('周末安排'));
  });

  it('没有「直接移动」的功能：复制过去再删掉原来的，不碰别的软件标记要删的信', async () => {
    const other = await env.deliver('INBOX', mail('别的软件标记要删'), { date: at(20), flags: ['\\Deleted'] });
    await env.deliver('INBOX', mail('要移动的'), { date: at(21) });
    const id = await idOf('要移动的', 'inbox');
    env.proxy.commands.length = 0;
    const result = await run((client) => moveMessages(client, [id], '工作'));
    assert.deepEqual([result.changed, result.newIds.length], [1, 1]);
    const { commands } = env.proxy;
    assert.ok(commands.some((command) => /^UID COPY \d+ "?&XeVPXA-"?$/.test(command)), commands.join('\n'));
    assert.ok(commands.some((command) => /^UID EXPUNGE \d+$/.test(command)));
    assert.ok(!commands.some((command) => /^(?:UID )?MOVE|^EXPUNGE/.test(command)));
    assert.equal((await run((client) => loadMessage(client, result.newIds[0]!))).subject, '要移动的');
    await env.direct.mailboxOpen('INBOX');
    assert.ok(await env.direct.fetchOne(String(other), { uid: true }, { uid: true }), '别的信还在');
    await env.direct.mailboxClose();
  });

  it('标记已读和星标；删除放进「已删除」', async () => {
    await env.deliver('INBOX', mail('处理一下'), { date: at(22) });
    const id = await idOf('处理一下', 'inbox');
    assert.equal((await run((client) => markMessages(client, [id], { read: true, starred: true }))).changed, 1);
    const [hit] = (await search({ subject: '处理一下' })).hits;
    assert.deepEqual([hit?.unread, hit?.starred], [false, true]);
    const trashed = await run((client) => moveMessages(client, [id], { role: 'trash' }));
    assert.deepEqual([trashed.changed, trashed.target.label], [1, '已删除']);
    assert.ok((await subjects({ folder: '已删除' })).includes('处理一下'));
  });

  it('没有执行时，说的是 163 的办法', async () => {
    const id = await idOf('装修方案', 'inbox');
    env.proxy.options.intercept = { command: /^UID (?:STORE|EXPUNGE)/i, answer: 'OK Completed' };
    await assert.rejects(run((client) => moveMessages(client, [id], '工作')), (error: Error) => {
      assert.match(error.message, /^163 邮箱没有执行移动。/);
      assert.doesNotMatch(error.message, /QQ|禁止收信软件删信/);
      return true;
    });
  });
});

describe('163：发信', () => {
  const send = (subject: string): ReturnType<typeof sendNew> => sendNew(pool, env.account, { to: ['a@example.com'], bcc: ['boss@example.com'], subject, body: 'x' });
  const copies = async (subject: string): Promise<number> => (await subjects({ folder: '已发送' })).filter((item) => item === subject).length;

  it('服务器自己存的那份晚一点才出现：等到了就不再存，不会有两份', async () => {
    Object.assign(env.smtp, { autoSave: true, autoSaveDelayMs: 120 });
    const result = await send('只要一份');
    assert.equal(result.savedToSent, true);
    await new Promise((resolve) => setTimeout(resolve, 200));
    assert.equal(await copies('只要一份'), 1);
    assert.equal(env.sent[0]?.from, 'tester@163.com');
    assert.deepEqual(env.sent[0]?.to, ['a@example.com', 'boss@example.com']);
    assert.ok(!env.sent[0]?.raw.toString().includes('boss@example.com'));
  });

  it('用户关掉了自动保存：等不到就自己存一份', async () => {
    const result = await send('自己存的');
    assert.equal(result.savedToSent, true);
    assert.equal(await copies('自己存的'), 1);
  });

  it('发送草稿：发出后草稿清掉', async () => {
    Object.assign(env.smtp, { autoSave: true });
    const draft = await run((client) => saveDraft(client, env.account, { to: ['a@example.com'], subject: '草稿发出', body: '正文' }));
    const result = await sendDraft(pool, env.account, draft.id!);
    assert.deepEqual([result.savedToSent, result.draftRemoved], [true, true]);
    assert.deepEqual([await copies('草稿发出'), (await subjects({ folder: '草稿箱' })).includes('草稿发出')], [1, false]);
  });

  it('被当成垃圾邮件拒收：说明没有发出去', async () => {
    env.smtp.rejectData = 'DT:SPM 163 smtp11,D8CowABXN_example,please see http://mail.163.com/help/help_spam_16.htm';
    await assert.rejects(send('拒收'), /没有发出去：163 邮箱拒绝了这封信（.*DT:SPM/);
    assert.equal(env.sent.length, 0);
  });
});

/** 163 所有邮箱的编号版本都是 1，两个账号里会有一模一样的编号。拿错了要拦下，不能动到另一封信。 */
describe('几个邮箱都连着', () => {
  const second = (): MailAccount => ({ ...env.account, address: SECOND_USER_163, authCode: SECOND_CODE });
  const list = (account: MailAccount, request: { limit?: number; cursor?: string } = {}): Promise<SearchResult> =>
    pool.run(account, { readOnly: true }, (client) => searchMessages(client, { criteria: { ...EMPTY_CRITERIA, folder: '合同' }, limit: 20, timeZone: zone, ...request }));
  const state = async (account: MailAccount): Promise<string[]> => (await list(account)).hits.map((hit) => `${hit.subject}${hit.unread ? '' : ' 已读'}`);

  before(async () => {
    for (const [account, owner] of [[env.account, '第一个'], [second(), '第二个']] as const) {
      await pool.run(account, { readOnly: false }, async (client) => {
        await client.mailboxCreate('合同');
        for (let n = 1; n <= 4; n++) await client.append('合同', mail(`${owner}的 ${n}`, { date: at(n) }), [], at(n));
        const drafts = (await listFolders(client)).find((folder) => folder.role === 'drafts')!;
        await client.append(drafts.path, mail(`${owner}的草稿`, { from: account.address, to: 'a@example.com' }), ['\\Draft'], at(5));
      });
    }
  });

  it('两个 163 邮箱：编号除了标记一模一样，拿错了每个工具都会拦下', async () => {
    const [mine, theirs] = [(await list(env.account)).hits, (await list(second())).hits];
    assert.deepEqual([mine.length, theirs.length], [4, 4]);
    const bare = (id: string): string => id.slice(id.indexOf('.') + 1);
    assert.match(mine[0]!.id, /^163-[0-9a-f]{6}\.[\w-]+\.1\.\d+$/);
    assert.deepEqual(mine.map((hit) => bare(hit.id)), theirs.map((hit) => bare(hit.id)), '不加标记就分不出来');
    assert.ok(mine.every((hit, index) => hit.id !== theirs[index]!.id));

    const wrong = theirs[0]!.id;
    const draft = (await pool.run(second(), { readOnly: true }, (client) => searchMessages(client, { criteria: { ...EMPTY_CRITERIA, folder: '草稿箱' }, limit: 5, timeZone: zone }))).hits.find((hit) => hit.subject === '第二个的草稿')!.id;
    const actions: Record<string, (client: ImapFlow) => Promise<unknown>> = {
      get_message: (client) => loadMessage(client, wrong),
      get_thread: (client) => loadThread(client, wrong, { self: env.account.address }),
      get_attachment: (client) => loadAttachment(client, wrong, undefined),
      mark_messages: (client) => markMessages(client, [mine[0]!.id, wrong], { read: true }),
      move_messages: (client) => moveMessages(client, [mine[0]!.id, wrong], '收件箱'),
      trash_messages: (client) => moveMessages(client, [wrong], { role: 'trash' }),
      update_draft: (client) => updateDraft(client, env.account, draft, { body: 'x' }),
      '回复 create_draft': (client) => saveDraft(client, env.account, { body: 'x', replyTo: wrong }),
      '转发 create_draft': (client) => saveDraft(client, env.account, { body: 'x', forward: wrong }),
    };
    const refused = /^MailError: 这是另一个邮箱的邮件编号，不能用在 163 邮箱（tester@163\.com）里。请用这个邮箱的 search_messages 重新查。$/;
    for (const [name, action] of Object.entries(actions)) await assert.rejects(run(action), (error: Error) => refused.test(`${error.name}: ${error.message}`), name);
    await assert.rejects(sendDraft(pool, env.account, draft), /这是另一个邮箱的邮件编号/);
    await assert.rejects(sendNew(pool, env.account, { to: ['a@example.com'], subject: 'x', body: 'x', replyTo: wrong }), /这是另一个邮箱的邮件编号/);
    assert.equal(env.sent.length, 0);
    assert.deepEqual(await state(env.account), ['第一个的 4', '第一个的 3', '第一个的 2', '第一个的 1'], '对的编号和错的混在一起时，也一封都没动');
    assert.deepEqual(await state(second()), ['第二个的 4', '第二个的 3', '第二个的 2', '第二个的 1']);
  });

  it('翻页用的 cursor 也分得清', async () => {
    const [mine, theirs] = [await list(env.account, { limit: 2 }), await list(second(), { limit: 2 })];
    assert.deepEqual((await list(env.account, { cursor: mine.cursor! })).hits.map((hit) => hit.subject), ['第一个的 2', '第一个的 1']);
    assert.deepEqual((await list(second(), { cursor: theirs.cursor! })).hits.map((hit) => hit.subject), ['第二个的 2', '第二个的 1']);
    await assert.rejects(list(env.account, { cursor: theirs.cursor! }), /这是另一个邮箱的 cursor，不能用在 163 邮箱（tester@163\.com）里。请在这个邮箱里重新搜索。/);
  });

  it('QQ 邮箱和 163 邮箱之间也分得清；QQ 邮箱旧对话里没有标记的编号还能用', () => {
    const [qq, other, first] = [{ provider: QQ, address: '10001@qq.com' }, { provider: QQ, address: '10002@qq.com' }, { provider: NETEASE, address: '10001@163.com' }];
    const ref = { folder: '合同', uidValidity: '1', uid: 5 };
    const id = encodeId(ref, qq);
    assert.match(id, /^qq-[0-9a-f]{6}\.5ZCI5ZCM\.1\.5$/);
    assert.deepEqual(decodeId(` ${id}\n`, qq), ref);
    for (const owner of [other, first]) assert.throws(() => decodeId(id, owner), /这是另一个邮箱的邮件编号/);
    assert.throws(() => decodeId(encodeId(ref, first), qq), /这是另一个邮箱的邮件编号，不能用在 QQ 邮箱（10001@qq\.com）里/);
    assert.deepEqual(decodeId('5ZCI5ZCM.1.5', qq), ref);
    assert.throws(() => decodeId('5ZCI5ZCM.1.5', first), /这是另一个邮箱的邮件编号/);
    // 编出来正好全是数字的文件夹名，不会当成标记
    assert.equal(decodeId('5520.1.5', qq).folder, '睴');
    for (const wrong of ['', '.', 'qq-', '1.5', 'SU5CT1g.1', `${id}.6`, `x.${id}`, id.replace('.5', '.0'), id.replace('5ZCI5ZCM', '')]) assert.throws(() => decodeId(wrong, qq), /邮件编号/, wrong);
  });
});

describe('163：连不上的时候', () => {
  const listen = async (server: Server): Promise<number> => {
    await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', resolve));
    return (server.address() as AddressInfo).port;
  };

  it('握手的第一个包一段就能发完：要拆成两段的话，有的服务器等不齐就不回应', async () => {
    const firstPacket = async (provider: Provider): Promise<number> => {
      let size = 0;
      const server = createServer((socket) => socket.once('data', (chunk) => ((size = chunk.length), socket.destroy())));
      const imapPort = await listen(server);
      await assert.rejects(new MailPool({ provider, endpoints: { imapHost: 'localhost', imapPort } }).verify(env.account));
      server.close();
      return size;
    };
    const size = await firstPacket(NETEASE);
    assert.ok(size > 100 && size < 1_200, `${size} 字节`);
  });

  /** 收信服务器换成另一台（或一个端口），看检查的结果和日志里关于它的那一行。 */
  const look = async (t: TestContext, imap: Server | number): Promise<{ result: { imap: boolean; smtp: boolean }; log: string }> => {
    const open = new Set<Socket>();
    const server = typeof imap === 'number' ? null : imap;
    server?.on('connection', (socket: Socket) => open.add(socket.on('error', () => {})));
    const imapPort = typeof imap === 'number' ? imap : await listen(imap);
    const logs = [t.mock.method(console, 'warn', () => {}), t.mock.method(console, 'info', () => {})];
    const target = new MailPool({ provider: NETEASE, endpoints: { ...env.endpoints, imapPort }, tls: pool.tls });
    const result = await new Reachability(target, { connect: 300, greeting: 300 }).status(async () => false);
    for (const socket of open) socket.destroy();
    server?.close();
    const lines = logs.flatMap(({ mock }) => mock.calls.map((call) => String(call.arguments[0])));
    return { result, log: lines.filter((line) => line.includes(`:${imapPort}`)).join('\n').replace(String(imapPort), '993') };
  };

  it('能连上时，日志写明用的是哪个地址', async (t) => {
    const { result, log } = await look(t, env.endpoints.imapPort);
    assert.deepEqual(result, { imap: true, smtp: true });
    assert.match(log, /^reachable: localhost:993, tried: (?:::1 \w+, )?127\.0\.0\.1 connected; \d+ ms$/);
  });

  it('日志写明卡在哪一步', async (t) => {
    const silent = await look(t, createServer(() => {}));
    assert.deepEqual(silent.result, { imap: false, smtp: true });
    assert.match(silent.log, /^unreachable: localhost:993 at tls handshake \(no answer\), tried: .*127\.0\.0\.1 connected; \d+ ms$/);
    const mute = await look(t, createTlsServer({ cert: env.certs.cert, key: env.certs.key }, () => {}));
    assert.match(mute.log, /at greeting \(no answer\)/);
    const full = await look(t, createTlsServer({ cert: env.certs.cert, key: env.certs.key }, (socket) => socket.end('* BYE too many connections\r\n')));
    assert.match(full.log, /at greeting \(unexpected answer\)/);
    const closed = createServer();
    const port = await listen(closed);
    await new Promise((resolve) => closed.close(resolve));
    assert.match((await look(t, port)).log, /at tcp connect \(\w+\), tried: .*127\.0\.0\.1 ECONNREFUSED; /);
  });
});
