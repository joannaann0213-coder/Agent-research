import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createServer as createWebServer, type IncomingMessage, type Server, type ServerResponse } from 'node:http';
import { type AddressInfo, connect as dial, createServer, type Socket } from 'node:net';
import { after, before, beforeEach, describe, it, type TestContext } from 'node:test';
import { setTimeout as sleep } from 'node:timers/promises';
import { Sealer } from '../src/auth/seal.ts';
import { type App, type AppOptions, createApp } from '../src/http/app.ts';
import { createNodeServer } from '../src/http/node-adapter.ts';
import { QUICK, Reachability } from '../src/http/reachability.ts';
import { HELPERS, LIMITS, type Parcel, Relay } from '../src/http/relay.ts';
import { MailPool } from '../src/mail/client.ts';
import { NETEASE, type Provider, QQ } from '../src/providers.ts';
import { connect, hidden, openConsent, submit, textOf } from './support/claude.ts';
import { TEST_USER, TEST_USER_126, TEST_USER_163 } from './support/dovecot.ts';
import { startEnv, type TestEnv } from './support/env.ts';
import { NETEASE_SERVER } from './support/flavours.ts';
import { sample } from './support/messages.ts';

/** 有的机器连不上 163 的收信服务器。网站分在几台机器上，哪台连不上，就把请求交给连得上的那台。 */

const SECRET = 'k7Qw9ZpL2mXc4VbN8sRt5YhJ3gFd6AeU';
/** 建一个要算几十毫秒，所以大家共用。 */
const sealer = new Sealer(SECRET);
const NAMES = ['主', 'm2', 'm3', 'm4'];
const quick: Provider = { ...NETEASE, sentCopyWaits: [50, 100, 200] };

let env: TestEnv;
before(async () => {
  env = await startEnv(NETEASE_SERVER);
  await env.deliver('INBOX', sample({ from: '老周 <zhou@163.com>', to: TEST_USER_163, subject: '装修方案', text: '图纸在附件里' }));
});
after(async () => await env.stop());
beforeEach(() => {
  env.sent.length = 0;
  Object.assign(env.smtp, { autoSave: true });
});

/** open 照常；slow 过半秒才有回应，和真的 163 差不多；silent 一直没有回应，连不上的机器多半是这样；closed 马上拒绝，测试跑得快。 */
type Way = 'open' | 'slow' | 'silent' | 'closed';

/** 一台机器通往收信服务器的路，随时可以换。 */
async function createDoor(): Promise<{ port: number; visits: () => number; set: (way: Way) => Promise<void> }> {
  const sockets = new Set<Socket>();
  let visits = 0;
  let way: Way = 'open';
  const server = createServer((socket) => {
    visits++;
    sockets.add(socket);
    socket.on('error', () => {}).on('close', () => sockets.delete(socket));
    if (way === 'silent') return;
    const back = dial(env.endpoints.imapPort, '127.0.0.1');
    back.on('error', () => {}).on('close', () => socket.destroy()).pipe(socket);
    socket.on('close', () => back.destroy());
    if (way === 'slow') setTimeout(() => socket.pipe(back), 500);
    else socket.pipe(back);
  });
  const listen = (port: number): Promise<void> => new Promise((resolve) => server.listen(port, '127.0.0.1', resolve));
  await listen(0);
  const { port } = server.address() as AddressInfo;
  return {
    port,
    visits: () => visits,
    set: async (next) => {
      if (next === way) return;
      way = next;
      for (const socket of sockets) socket.destroy();
      if (way === 'closed') await new Promise((resolve) => server.close(resolve));
      else if (!server.listening) await listen(port);
    },
  };
}

interface Site {
  base: string;
  /** 交接的记录：「m2 问」是问它能不能连上，「m3 办」是把请求交给它。 */
  log: string[];
  /** 交出去的请求，拆开信封看到的内容。 */
  parcels: (Parcel & { exp: number })[];
  doors: Record<string, Awaited<ReturnType<typeof createDoor>>>;
  /** 平台出错时怎么办。返回 true 就不用照常处理了。 */
  fault: ((name: string, response: ServerResponse) => boolean) | null;
  /** 只让这几台连得上收信服务器。 */
  only: (...names: string[]) => Promise<void>;
}

const poolTo = (imapPort: number): MailPool => new MailPool({ provider: quick, endpoints: { ...env.endpoints, imapPort }, tls: { ca: env.certs.ca } });

/** 四台机器的网站。前面有一层按网址分发，和 Vercel 一样。 */
async function startSite(t: TestContext, options: AppOptions = { helpers: ['/api/m2', '/api/m3', '/api/m4'] }, poolOf = (_name: string, imapPort: number): MailPool => poolTo(imapPort)): Promise<Site> {
  t.mock.method(console, 'info', () => {});
  t.mock.method(console, 'warn', () => {});
  const site: Site = { base: '', log: [], parcels: [], doors: {}, fault: null, only: async (...names) => void (await Promise.all(Object.entries(site.doors).map(([name, door]) => door.set(names.includes(name) ? 'open' : 'closed')))) };
  const apps: App[] = [];
  const machines = new Map<string, Server>();
  for (const name of NAMES) {
    const door = (site.doors[name] = await createDoor());
    const app = createApp({ env: { QQMAIL_SECRET: SECRET, QQMAIL_ALLOWED: `${TEST_USER}, ${TEST_USER_163}, ${TEST_USER_126}` }, pools: [poolOf(name, door.port)], ...options });
    apps.push(app);
    machines.set(name, createNodeServer(app));
  }
  const used = new WeakSet<object>();
  const front = createWebServer((request: IncomingMessage, response: ServerResponse) => {
    const name = /^\/api\/(m\d+)$/.exec(request.url ?? '')?.[1];
    const machine = machines.get(name ?? '主');
    if (name) {
      const parcel = sealer.open<Parcel>('parcel', request.headers['x-mail-parcel']);
      // 平台会在两次请求之间冻结机器，醒来时以前的连接已经断了
      if (parcel && used.has(request.socket)) return void request.socket.destroy();
      used.add(request.socket);
      if (parcel?.work) site.parcels.push(parcel);
      site.log.push(`${name} ${parcel?.work ? '办' : '问'}`);
      // 平台会加上这些
      for (const [key, value] of Object.entries({ 'x-vercel-id': 'hkg1::abc', server: 'Vercel', age: '0', 'strict-transport-security': 'max-age=63072000' })) response.setHeader(key, value);
      if (site.fault?.(name, response)) return;
    }
    if (machine) machine.emit('request', request, response);
    else response.writeHead(404).end();
  });
  await new Promise<void>((resolve) => front.listen(0, '127.0.0.1', resolve));
  site.base = `http://localhost:${(front.address() as AddressInfo).port}`;
  t.after(async () => {
    await site.only();
    await Promise.all(apps.map((app) => app.close()));
    front.closeAllConnections();
    front.close();
  });
  return site;
}

type Reply = 'done' | 'refused' | null;

/** 只模仿那几份程序的答复。reply 收到的是「m2 问」或「m3 办」；返回 null 就一直不答复。 */
async function startHelpers(t: TestContext, reply: (line: string) => Reply | Promise<Reply>): Promise<{ origin: string; log: string[]; work: (relay: Relay) => Promise<Response | null> }> {
  for (const name of ['info', 'warn'] as const) t.mock.method(console, name, () => {});
  const log: string[] = [];
  const server = createWebServer(async (request, response) => {
    const parcel = sealer.open<Parcel>('parcel', request.headers['x-mail-parcel']);
    const line = `${request.url!.slice('/api/'.length)} ${parcel?.work ? '办' : '问'}`;
    log.push(line);
    const outcome = await reply(line);
    if (outcome) response.writeHead(outcome === 'done' ? 204 : 503, { 'x-mail-outcome': outcome }).end();
  });
  await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', resolve));
  t.after(() => (server.closeAllConnections(), server.close()));
  const origin = `http://localhost:${(server.address() as AddressInfo).port}`;
  return { origin, log, work: async (relay) => await relay.handOver(origin, { base: '/163' }, new Request(`${origin}/163/mcp`, { method: 'POST' }), '{}', '203.0.113.9') };
}

/** 取出交接的记录：把请求交给了谁，之前按顺序问过谁。电脑忙的时候可能多问一台，所以两样分开看。 */
const handed = (site: Site): { asked: string[]; given: string[] } => {
  const lines = site.log.splice(0).map((line) => line.split(' ') as [string, string]);
  const pick = (kind: string): string[] => lines.filter(([, item]) => item === kind).map(([name]) => name);
  return { asked: pick('问'), given: pick('办') };
};
const status = async (base: string): Promise<unknown> => await (await fetch(`${base}/status`)).json();

describe('有的机器连不上 163', () => {
  it('这台连得上时，不麻烦别的机器', async (t) => {
    const site = await startSite(t);
    const { client } = await connect(`${site.base}/163`);
    assert.match(textOf(await client.callTool({ name: 'search_messages', arguments: {} })), /1\. 装修方案/);
    assert.deepEqual(await status(`${site.base}/163`), { ready: true, imap: true, smtp: true });
    assert.deepEqual(site.log, []);
  });

  it('这台连不上：授权和工具都交给连得上的那台，用户看不出区别；以后直接找它', async (t) => {
    const site = await startSite(t);
    await site.only('m3');
    const { client } = await connect(`${site.base}/163`, { send: '1' });
    const first = handed(site);
    assert.deepEqual([first.asked.slice(0, 2), first.given], [['m2', 'm3'], ['m3']]);

    assert.equal((await client.listTools()).tools.length, 13);
    assert.deepEqual(site.log.splice(0), [], '不用连邮箱的请求，自己就能答');

    assert.match(textOf(await client.callTool({ name: 'search_messages', arguments: {} })), /1\. 装修方案/);
    assert.match(textOf(await client.callTool({ name: 'check_connection', arguments: {} })), /^163 邮箱已经连上，可以正常使用。/);
    assert.match(textOf(await client.callTool({ name: 'send_message', arguments: { to: ['a@example.com'], subject: '换台机器发', body: '你好' } })), /已从 tester@163\.com 发出/);
    assert.deepEqual(site.log.splice(0), ['m3 办', 'm3 办', 'm3 办']);
    assert.equal(env.sent.length, 1);
    assert.deepEqual(await status(`${site.base}/163`), { ready: true, imap: true, smtp: true });
  });

  it('只带办事要用的标头；答复里去掉交接的记号，页面的安全设置都还在', async (t) => {
    const site = await startSite(t);
    await site.only('m2');
    const { page } = await openConsent(`${site.base}/163/mcp`);
    const answer = await submit(`${site.base}/163`, page, { auth_code: 'wrongwrongwrong1' }, { cookie: 'a=1', 'x-other': '1', 'x-forwarded-for': '203.0.113.9' });
    assert.match(await answer.text(), /163 邮箱没有接受这个邮箱和授权码/);
    const { work, exp } = site.parcels[0]!;
    const left = exp - Date.now() / 1000;
    assert.ok(left > 0 && left <= 60, `信封一分钟就过期，现在还剩 ${left} 秒`);
    assert.deepEqual([work?.url, work?.ip], [`${site.base}/163/authorize`, '203.0.113.9']);
    assert.deepEqual(Object.keys(work?.headers ?? {}).sort(), ['accept', 'content-type', 'origin']);
    assert.deepEqual([...answer.headers.keys()].filter((name) => /^x-(?:mail|vercel)-/.test(name)), []);
    const own = await submit(`${site.base}/163`, page, { address: 'x@example.com' });
    const settings = (response: Response): string[] => [...response.headers].filter(([name]) => name !== 'date').map(([name, value]) => `${name}: ${value.replace(/'(?:nonce|sha256)-[^']+'/g, '')}`).sort();
    assert.deepEqual(settings(answer), settings(own), '和自己办的一样');

    const { client } = await connect(`${site.base}/163`);
    await client.callTool({ name: 'list_folders', arguments: {} });
    assert.deepEqual(Object.keys(site.parcels.at(-1)!.work!.headers).sort(), ['accept', 'authorization', 'content-type', 'mcp-protocol-version']);
  });

  it('连不上的机器多半是一直没有回应：几秒以内就换到连得上的，不会干等', { timeout: 20_000 }, async (t) => {
    const site = await startSite(t);
    for (const name of ['主', 'm2', 'm3']) await site.doors[name]!.set('silent');
    await site.doors['m4']!.set('slow');
    const { page } = await openConsent(`${site.base}/163/mcp`);
    const started = Date.now();
    assert.equal((await submit(`${site.base}/163`, page, {})).status, 303);
    const took = Date.now() - started;
    assert.ok(took < 8_000, `用了 ${took} 毫秒`);
  });

  it('帮忙的那台后来也连不上了：下一次就换别的机器', async (t) => {
    const site = await startSite(t);
    await site.only('m3');
    const { client } = await connect(`${site.base}/163`);
    await site.only('m4');
    assert.match(textOf(await client.callTool({ name: 'search_messages', arguments: {} })), /连不上邮件服务器/);
    site.log.length = 0;
    assert.match(textOf(await client.callTool({ name: 'search_messages', arguments: {} })), /1\. 装修方案/);
    assert.deepEqual(site.log.splice(0), ['m3 办', 'm2 问', 'm4 问', 'm4 办']);
    assert.match(textOf(await client.callTool({ name: 'search_messages', arguments: {} })), /1\. 装修方案/);
    assert.deepEqual(site.log.splice(0), ['m4 办']);
  });

  it('首页检查时找到的那台，办事时直接找它', async (t) => {
    const site = await startSite(t);
    await site.only('m3');
    assert.deepEqual(await status(`${site.base}/163`), { ready: true, imap: true, smtp: true });
    assert.deepEqual(handed(site).given, []);
    await connect(`${site.base}/163`);
    assert.deepEqual(site.log, ['m3 办']);
  });

  it('首页的检查不凭印象：上次办成的那台现在也连不上，就说连不上', async (t) => {
    const site = await startSite(t);
    await site.only('m3');
    const { client } = await connect(`${site.base}/163`);
    await site.only();
    await client.callTool({ name: 'search_messages', arguments: {} });
    site.log.length = 0;
    assert.deepEqual(await status(`${site.base}/163`), { ready: true, imap: false, smtp: true });
    assert.equal(site.log.splice(0)[0], 'm3 问');
    await client.callTool({ name: 'search_messages', arguments: {} });
    assert.equal(site.log[0], 'm2 问', '以后不再先找它');
  });

  it('同一家的几个后缀，服务器不一样：按邮箱自己的那台来看连不连得上', async (t) => {
    // 只有 m3 连得上 126 的服务器；163 的都连得上
    const site = await startSite(t, undefined, (name, imapPort) => {
      const near = { imap: 'localhost', smtp: 'localhost' };
      const servers = new Map([['163.com', near], ['126.com', name === 'm3' ? near : { ...near, imap: '127.0.0.2' }]]);
      return new MailPool({ provider: { ...quick, servers }, endpoints: { imapPort, smtpPort: env.endpoints.smtpPort }, tls: { ca: env.certs.ca } });
    });
    const one = await connect(`${site.base}/163`);
    assert.match(textOf(await one.client.callTool({ name: 'search_messages', arguments: {} })), /1\. 装修方案/);
    assert.deepEqual(site.log, []);
    const other = await connect(`${site.base}/163/2`, { address: TEST_USER_126 });
    assert.match(textOf(await other.client.callTool({ name: 'check_connection', arguments: {} })), /已经连上[^]*✓ 登录：tester@126\.com/);
    assert.deepEqual(handed(site).given, ['m3', 'm3']);
  });

  it('从 Vercel 的临时网址打开也一样：找别的机器时用正式网址，因为临时的要登录才进得去', async (t) => {
    for (const name of ['info', 'warn'] as const) t.mock.method(console, name, () => {});
    const settings = { VERCEL: '1', VERCEL_PROJECT_PRODUCTION_URL: 'mail.example.com', QQMAIL_SECRET: SECRET, QQMAIL_ALLOWED: TEST_USER_163 };
    const [main, helper] = [createApp({ env: settings, pools: [poolTo(1)] }), createApp({ env: settings, pools: [poolTo(env.endpoints.imapPort)] })];
    t.after(async () => await Promise.all([main.close(), helper.close()]));
    t.mock.method(globalThis, 'fetch', async (input: string | URL, init?: RequestInit) => {
      const request = new Request(input, init);
      const { host, pathname } = new URL(request.url);
      if (host === 'mail.example.com') return await helper.handle(request);
      return pathname.startsWith('/api/') ? new Response('Authentication Required', { status: 401 }) : await main.handle(request);
    });
    const base = 'https://mail-abc123-someone.vercel.app/163';
    assert.deepEqual(await status(base), { ready: true, imap: true, smtp: true });
    const { client } = await connect(base);
    assert.match(textOf(await client.callTool({ name: 'search_messages', arguments: {} })), /1\. 装修方案/);
  });

  it('自己这台后来连不上了：也一样', async (t) => {
    const site = await startSite(t);
    const { client } = await connect(`${site.base}/163`);
    await site.only('m2');
    assert.match(textOf(await client.callTool({ name: 'search_messages', arguments: {} })), /连不上邮件服务器/);
    assert.deepEqual(site.log.splice(0), []);
    assert.match(textOf(await client.callTool({ name: 'search_messages', arguments: {} })), /1\. 装修方案/);
    const { asked, given } = handed(site);
    assert.deepEqual([asked[0], given], ['m2', ['m2']]);
  });

  it('上次那台退回来、别的都连不上时，最后再问它一次：一份程序可能同时开着几台机器', async (t) => {
    const site = await startSite(t);
    const { client } = await connect(`${site.base}/163`);
    await site.only('m3');
    await client.callTool({ name: 'search_messages', arguments: {} });
    assert.match(textOf(await client.callTool({ name: 'search_messages', arguments: {} })), /1\. 装修方案/);
    site.log.length = 0;
    // 第一次交到了连不上的那台机器上
    site.fault = (_name, response) => site.log.length === 1 && (response.writeHead(503, { 'x-mail-outcome': 'refused' }).end(), true);
    assert.match(textOf(await client.callTool({ name: 'search_messages', arguments: {} })), /1\. 装修方案/);
    assert.deepEqual(site.log.splice(0), ['m3 办', 'm2 问', 'm4 问', 'm3 问', 'm3 办']);
  });

  it('哪台都连不上：照常说明原因；一恢复就能用', async (t) => {
    const site = await startSite(t);
    const { client } = await connect(`${site.base}/163`);
    await site.only();
    await client.callTool({ name: 'search_messages', arguments: {} });
    const result = await client.callTool({ name: 'search_messages', arguments: {} });
    assert.deepEqual([result.isError, /连不上邮件服务器（ECONNREFUSED）/.test(textOf(result))], [true, true]);
    assert.deepEqual(site.log.splice(0), ['m2 问', 'm3 问', 'm4 问']);
    assert.deepEqual(await status(`${site.base}/163`), { ready: true, imap: false, smtp: true });
    site.log.length = 0;
    await status(`${site.base}/163`);
    assert.deepEqual(site.log, [], '一分钟内不重复问');
    await site.only('主');
    assert.match(textOf(await client.callTool({ name: 'search_messages', arguments: {} })), /1\. 装修方案/);
    assert.deepEqual(site.log, []);
  });

  it('哪台都连不上时，说清楚和用户的网络没有关系，什么时候再试', async (t) => {
    const site = await startSite(t, { pools: [], env: { VERCEL: '1', QQMAIL_SECRET: SECRET, QQMAIL_ALLOWED: TEST_USER_163, MAIL163_IMAP_HOST: 'localhost', MAIL163_IMAP_PORT: '1' } });
    const { page } = await openConsent(`${site.base}/163/mcp`);
    assert.match(await (await submit(`${site.base}/163`, page, {})).text(), /连不上邮件服务器（ECONNREFUSED）。这是网站和 163 邮箱之间没连上，和你的网络没有关系。请过十几分钟再试。/);
  });

  it('都说连不上，自己再试却连上了：以后就自己办，不再问一圈', async (t) => {
    const site = await startSite(t);
    const { client } = await connect(`${site.base}/163`);
    await site.only();
    await client.callTool({ name: 'search_messages', arguments: {} });
    // 问完最后一台时，自己这台恢复了
    let asked = 0;
    site.fault = () => (++asked === 3 && void site.doors['主']!.set('open'), false);
    assert.match(textOf(await client.callTool({ name: 'search_messages', arguments: {} })), /1\. 装修方案/);
    assert.deepEqual(handed(site), { asked: ['m2', 'm3', 'm4'], given: [] });
    assert.match(textOf(await client.callTool({ name: 'search_messages', arguments: {} })), /1\. 装修方案/);
    assert.deepEqual(site.log, []);
  });

  it('交出去以后断了线或平台出错：如实说，不会再交给别的机器，信不会发两遍', async (t) => {
    const site = await startSite(t);
    await site.only('m3', 'm4');
    const { client } = await connect(`${site.base}/163`, { send: '1' });
    const send = async (subject: string): Promise<unknown> => await client.callTool({ name: 'send_message', arguments: { to: ['a@example.com'], subject, body: 'x' } });
    const broken: Record<string, NonNullable<Site['fault']>> = {
      // 信已经发出去了，只是答复没有传回来
      断线: (_name, response) => ((response.writeHead = () => (response.destroy(), response)), false),
      答复只传回一半: (_name, response) => {
        response.writeHead(200, { 'x-mail-outcome': 'done', 'content-type': 'application/json', 'content-length': '1000' }).write('{"jsonrpc":');
        setTimeout(() => response.destroy(), 20);
        return true;
      },
      平台出错: (_name, response) => (response.writeHead(504, { 'x-vercel-error': 'FUNCTION_INVOCATION_TIMEOUT' }).end('An error occurred'), true),
    };
    for (const [name, fault] of Object.entries(broken)) {
      site.log.length = 0;
      env.sent.length = 0;
      site.fault = (machine, response) => site.log.at(-1)!.endsWith('办') && fault(machine, response);
      const result = await send(name);
      assert.match(textOf(result), /^和邮件服务器的连接中断了，不知道有没有办成。如果是在发信或改动邮件，请先看看结果/, name);
      assert.equal((result as { isError?: boolean }).isError, true);
      assert.equal(handed(site).given.length, 1, name);
      assert.equal(env.sent.length, name === '断线' ? 1 : 0);
      site.fault = null;
    }
    assert.match(textOf(await send('恢复了')), /发出/);
    const { asked, given } = handed(site);
    assert.deepEqual([asked[0], given.length], ['m2', 1], '出过错的那台不再直接找，重新问一遍');
  });

  it('交出去以后一直没有答复：赶在平台切断之前如实说，不会再交给别的机器', { timeout: 20_000 }, async (t) => {
    const { log, work } = await startHelpers(t, (line) => (line.endsWith('问') ? 'done' : null));
    const relay = new Relay(sealer, ['/api/m2', '/api/m3'], { timeout: 300 });
    const started = Date.now();
    await assert.rejects(work(relay), { code: 'timeout' });
    assert.ok(Date.now() - started < 3_000);
    assert.equal(log.filter((line) => line.endsWith('办')).length, 1);

    // 自己先检查，再转交，加起来也要赶在前面；问别的机器时，要等得到它检查完
    const { functions } = JSON.parse(readFileSync(new URL('../cloud/vercel.json', import.meta.url), 'utf8')) as { functions: Record<string, { maxDuration: number }> };
    const check = QUICK.connect + QUICK.greeting;
    assert.ok(check + LIMITS.timeout < functions['api/*.mjs']!.maxDuration * 1_000 - 4_000);
    assert.ok(check < LIMITS.askTimeout && LIMITS.askTimeout < 10_000);
  });

  it('问别的机器时，有一台一直不答复：不耽误问下一台，也不会一直等它', { timeout: 20_000 }, async (t) => {
    let others: 'done' | 'refused' = 'done';
    const { origin, log } = await startHelpers(t, (line) => (line.startsWith('m2 ') ? null : others));
    const started = Date.now();
    assert.equal(await new Relay(sealer, ['/api/m2', '/api/m3']).anyone(origin, { base: '/163' }), true);
    assert.ok(Date.now() - started < 3_000);
    others = 'refused';
    assert.equal(await new Relay(sealer, ['/api/m2', '/api/m3'], { askTimeout: 500 }).anyone(origin, { base: '/163' }), false);
    assert.ok(Date.now() - started < 6_000);
    assert.deepEqual(log, ['m2 问', 'm3 问', 'm2 问', 'm3 问']);
  });

  it('前面有连得上的，就不用把后面的都叫醒', async (t) => {
    const { origin, log } = await startHelpers(t, async () => await sleep(50, 'done'));
    assert.equal(await new Relay(sealer, HELPERS).anyone(origin, { base: '/163' }), true);
    assert.ok(log.length < 4, `问了 ${log.length} 台`);
  });

  it('检查的时候，别的请求已经换到另一台：不会因此说都连不上', async (t) => {
    let release = (): void => {};
    let able = 'm3';
    const { origin, log, work } = await startHelpers(t, async (line) => {
      if (line === 'm3 问' && able === 'm4') await new Promise<void>((resolve) => (release = resolve));
      return line.startsWith(able) ? 'done' : 'refused';
    });
    const relay = new Relay(sealer, ['/api/m2', '/api/m3', '/api/m4']);
    await work(relay);
    able = 'm4';
    // 检查时先问上次的 m3，它迟迟不答；这时另一个请求发现 m3 不行，换到了 m4
    const check = relay.anyone(origin, { base: '/163' });
    while (log.at(-1) !== 'm3 问') await sleep(5);
    assert.equal((await work(relay))?.status, 204);
    log.length = 0;
    release();
    assert.equal(await check, true);
    await work(relay);
    assert.equal(log.at(-1), 'm4 办');
  });

  it('检查的结果只记一阵子：「能」记一分钟，「不能」主程序记五分钟、帮忙的记二十秒', async (t) => {
    for (const name of ['info', 'warn'] as const) t.mock.method(console, name, () => {});
    t.mock.timers.enable({ apis: ['Date'], now: Date.now() });
    const door = await createDoor();
    t.after(async () => await door.set('closed'));
    const reachability = new Reachability(poolTo(door.port), { connect: 300, greeting: 300 });
    /** 过这么多秒再检查一次：结果，和到现在为止真正去连了几次。 */
    const later = async (seconds: number, no?: number): Promise<[boolean, number]> => {
      t.mock.timers.setTime(Date.now() + seconds * 1_000);
      return [await reachability.imap(no === undefined ? {} : { no }), door.visits()];
    };
    assert.deepEqual([await later(0), await later(59), await later(2)], [[true, 1], [true, 1], [true, 2]]);
    await door.set('silent');
    assert.deepEqual([await later(61), await later(299), await later(2)], [[false, 3], [false, 3], [false, 4]]);
    assert.deepEqual([await later(19, 20_000), await later(2, 20_000)], [[false, 4], [false, 5]]);

    // 帮忙的机器用的是二十秒
    const app = createApp({ env: { QQMAIL_SECRET: SECRET, QQMAIL_ALLOWED: TEST_USER_163 }, helpers: ['/api/m2'], pools: [poolTo(door.port)] });
    t.after(async () => await app.close());
    const ask = async (): Promise<string | null> => (await app.handle(new Request('https://mail.example.com/api/m2', { method: 'POST', headers: { 'x-mail-parcel': sealer.seal('parcel', { base: '/163' }, 60) } }))).headers.get('x-mail-outcome');
    await door.set('closed');
    assert.equal(await ask(), 'refused');
    await door.set('open');
    assert.equal(await ask(), 'refused');
    t.mock.timers.setTime(Date.now() + 21_000);
    assert.equal(await ask(), 'done');
  });

  it('授权时断了线：请用户再试一次，填好的内容还在', async (t) => {
    const site = await startSite(t);
    await site.only('m2');
    const { page } = await openConsent(`${site.base}/163/mcp`);
    site.fault = (_name, response) => site.log.at(-1) === 'm2 办' && (response.destroy(), true);
    const text = await (await submit(`${site.base}/163`, page, {})).text();
    assert.match(text, /和邮件服务器的连接中断了，请再试一次。/);
    assert.match(text, /value="tester@163\.com"/);
    site.fault = null;
    assert.equal((await submit(`${site.base}/163`, page, {})).status, 303);
  });

  it('试授权码的次数还是一起算，换机器也绕不过去', async (t) => {
    const site = await startSite(t);
    await site.only('m2');
    const { page } = await openConsent(`${site.base}/163/mcp`);
    const attempt = async (code: string): Promise<string> => await (await submit(`${site.base}/163`, page, { auth_code: code })).text();
    const wrong = async (times: number): Promise<void> => {
      const pages = await Promise.all(Array.from({ length: times }, async (_, n) => await attempt(`wrongwrongwrong${n}`)));
      for (const text of pages) assert.match(text, /没有接受这个邮箱和授权码/);
    };
    await wrong(7);
    assert.equal((await submit(`${site.base}/163`, page, {})).status, 303);
    // 成功一次就重新数
    await wrong(8);
    site.log.length = 0;
    assert.match(await attempt('wrongwrongwrong9'), /试的次数太多了/);
    assert.deepEqual(site.log, []);

    /** 主程序换了一台新的机器，不记得试过几次。帮忙的那台也在数。 */
    const fromAnother = async (ip: string, address: string): Promise<string> => {
      const work = { url: `${site.base}/163/authorize`, headers: { 'content-type': 'application/x-www-form-urlencoded', origin: site.base }, ip };
      const body = new URLSearchParams({ request: hidden(page), address, auth_code: 'wrongwrongwrong9' });
      return await (await fetch(`${site.base}/api/m2`, { method: 'POST', headers: { connection: 'close', 'x-mail-parcel': sealer.seal('parcel', { base: '/163', work }, 60) }, body })).text();
    };
    assert.match(await fromAnother('203.0.113.7', TEST_USER_163), /试的次数太多了/);
    // 数的是访问者自己的地址，不是交来的那台机器的，不然大家会互相连累
    for (const text of await Promise.all(Array.from({ length: 20 }, async () => await fromAnother('203.0.113.8', 'stranger@163.com')))) assert.match(text, /不在允许名单里/);
    assert.match(await fromAnother('203.0.113.8', 'stranger@163.com'), /试的次数太多了/);
    assert.match(await fromAnother('203.0.113.9', 'stranger@163.com'), /不在允许名单里/);
  });

  it('别人直接访问那几份程序：和不存在一样，也不会去连邮件服务器', async (t) => {
    const site = await startSite(t);
    const { browser } = await connect(`${site.base}/163`);
    const visits = site.doors['m2']!.visits();
    const seal = (secret: string, parcel: Parcel, seconds = 60): string => new Sealer(secret).seal('parcel', { ...parcel }, seconds);
    const work = { url: `${site.base}/163/mcp`, headers: {}, ip: '203.0.113.9' };
    const wrong: Record<string, string | null> = {
      没有信封: null,
      乱写的: 'x'.repeat(200),
      别的用途的: browser.saved!.access_token,
      用别的密钥封的: seal('another-secret-another-secret-12', { base: '/163', work }),
      过期的: seal(SECRET, { base: '/163', work }, -1),
      没有这种邮箱: seal(SECRET, { base: '/gmail', work }),
    };
    for (const [name, parcel] of Object.entries(wrong)) {
      for (const method of ['GET', 'POST']) {
        const response = await fetch(`${site.base}/api/m2`, { method, headers: { connection: 'close', ...(parcel ? { 'x-mail-parcel': parcel } : {}) } });
        assert.deepEqual([response.status, await response.json()], [404, { error: 'not_found' }], `${name} ${method}`);
      }
    }
    assert.equal(site.doors['m2']!.visits(), visits);
    const right = await fetch(`${site.base}/api/m2`, { method: 'POST', headers: { connection: 'close', 'x-mail-parcel': seal(SECRET, { base: '/163' }) } });
    assert.equal(right.status, 204);
  });

  it('没设好密钥时不开放：不然谁都能仿造信封', async () => {
    for (const secret of ['', 'a'.repeat(32)]) {
      const app = createApp({ env: { VERCEL: '1', QQMAIL_SECRET: secret, QQMAIL_ALLOWED: TEST_USER_163 }, pools: [env.pool] });
      const response = await app.handle(new Request('https://x.vercel.app/api/m2', { method: 'POST', headers: { 'x-mail-parcel': new Sealer(secret).seal('parcel', { base: '/163' }, 60) } }));
      assert.deepEqual([response.status, response.headers.get('x-mail-outcome')], [503, null]);
      await app.close();
    }
  });

  it('QQ 邮箱没有这个问题，不转交', async (t) => {
    const site = await startSite(t, { helpers: ['/api/m2', '/api/m3', '/api/m4'], pools: [new MailPool({ provider: QQ, endpoints: { ...env.endpoints, imapPort: 1 }, tls: { ca: env.certs.ca } })] });
    assert.deepEqual(await status(site.base), { ready: true, imap: false, smtp: true });
    assert.deepEqual(site.log, []);
  });

  it('只有在 Vercel 上才有别的机器', async (t) => {
    const vercel = await startSite(t, {});
    await vercel.only('m2');
    assert.deepEqual([await status(`${vercel.base}/163`), vercel.log], [{ ready: true, imap: false, smtp: true }, []]);
    assert.equal((await fetch(`${vercel.base}/api/m2`, { method: 'POST' })).status, 404);

    const settings = { VERCEL: '1', QQMAIL_SECRET: SECRET, QQMAIL_ALLOWED: TEST_USER_163 };
    const cloud = await startSite(t, { env: settings });
    await cloud.only('m4');
    assert.deepEqual(await status(`${cloud.base}/163`), { ready: true, imap: true, smtp: true });
    const { asked } = handed(cloud);
    assert.deepEqual(asked.slice(0, 3), ['m2', 'm3', 'm4']);
    assert.ok(asked.every((name) => HELPERS.includes(`/api/${name}`)));
  });
});
