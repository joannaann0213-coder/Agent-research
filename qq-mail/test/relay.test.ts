import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { createServer as createWebServer, type IncomingMessage, type Server, type ServerResponse } from 'node:http';
import { type AddressInfo, connect as dial, createServer, type Socket } from 'node:net';
import { after, before, beforeEach, describe, it, type TestContext } from 'node:test';
import { Sealer } from '../src/auth/seal.ts';
import { type App, type AppOptions, createApp } from '../src/http/app.ts';
import { createNodeServer } from '../src/http/node-adapter.ts';
import { HELPERS, type Parcel } from '../src/http/relay.ts';
import { MailPool } from '../src/mail/client.ts';
import { NETEASE, type Provider, QQ } from '../src/providers.ts';
import { connect, openConsent, submit, textOf } from './support/claude.ts';
import { TEST_USER, TEST_USER_163 } from './support/dovecot.ts';
import { startEnv, type TestEnv } from './support/env.ts';
import { NETEASE_SERVER } from './support/flavours.ts';
import { sample } from './support/messages.ts';

/** 有的机器连不上 163 的收信服务器。网站分在几台机器上，哪台连不上，就把请求交给连得上的那台。 */

const SECRET = 'k7Qw9ZpL2mXc4VbN8sRt5YhJ3gFd6AeU';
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

/** 一台机器通往收信服务器的路，随时可以断开再接上。 */
async function createDoor(): Promise<{ port: number; visits: () => number; set: (open: boolean) => Promise<void> }> {
  const sockets = new Set<Socket>();
  let visits = 0;
  const server = createServer((socket) => {
    visits++;
    const back = dial(env.endpoints.imapPort, '127.0.0.1');
    for (const [from, to] of [[socket, back], [back, socket]] as const) {
      sockets.add(from);
      from.on('error', () => {}).on('close', () => (sockets.delete(from), to.destroy()));
      from.pipe(to);
    }
  });
  const listen = (port: number): Promise<void> => new Promise((resolve) => server.listen(port, '127.0.0.1', resolve));
  await listen(0);
  const { port } = server.address() as AddressInfo;
  return {
    port,
    visits: () => visits,
    set: async (open) => {
      if (open === server.listening) return;
      if (open) return await listen(port);
      const closed = new Promise((resolve) => server.close(resolve));
      for (const socket of sockets) socket.destroy();
      await closed;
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
  /** 哪几台结束了自己。平台随后会换上新的一台，新的这台连不连得上由 fresh 决定。 */
  retired: string[];
  fresh: string[];
}

/** 四台机器的网站。前面有一层按网址分发，和 Vercel 一样。 */
async function startSite(t: TestContext, options: AppOptions = { helpers: ['/api/m2', '/api/m3', '/api/m4'] }): Promise<Site> {
  t.mock.method(console, 'info', () => {});
  t.mock.method(console, 'warn', () => {});
  const site: Site = { base: '', log: [], parcels: [], doors: {}, fault: null, retired: [], fresh: [], only: async (...names) => void (await Promise.all(Object.entries(site.doors).map(([name, door]) => door.set(names.includes(name))))) };
  const apps: App[] = [];
  /** 在这个位置上启动一台机器。它结束自己以后，换上新的。 */
  const start = (name: string): Server => {
    const pool = new MailPool({ provider: quick, endpoints: { ...env.endpoints, imapPort: site.doors[name]!.port }, tls: { ca: env.certs.ca } });
    const retire = (): void => {
      site.retired.push(name);
      if (site.fresh.includes(name)) void site.doors[name]!.set(true);
      machines.set(name, start(name));
    };
    const app = createApp({ env: { QQMAIL_SECRET: SECRET, QQMAIL_ALLOWED: `${TEST_USER}, ${TEST_USER_163}` }, pools: [pool], retire, ...options });
    apps.push(app);
    return createNodeServer(app);
  };
  for (const name of NAMES) site.doors[name] = await createDoor();
  const machines = new Map(NAMES.map((name) => [name, start(name)]));
  const sealer = new Sealer(SECRET);
  const front = createWebServer((request: IncomingMessage, response: ServerResponse) => {
    const name = /^\/api\/(m\d+)$/.exec(request.url ?? '')?.[1];
    const machine = machines.get(name ?? '主');
    if (name) {
      const parcel = sealer.open<Parcel>('parcel', request.headers['x-mail-parcel']);
      if (parcel?.work) site.parcels.push(parcel);
      site.log.push(`${name} ${parcel?.work ? '办' : '问'}`);
      response.setHeader('x-vercel-id', 'hkg1::abc');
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
    assert.deepEqual([site.retired.includes('m2'), site.retired.includes('m3')], [true, false], '连不上的那台结束自己，连得上的留着');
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

  it('连不上的帮手会换成新的；都说连不上时再问一遍，问到的是新的', async (t) => {
    const site = await startSite(t);
    const { client } = await connect(`${site.base}/163`);
    await site.only();
    await client.callTool({ name: 'search_messages', arguments: {} });
    site.fresh = ['m3'];
    assert.match(textOf(await client.callTool({ name: 'search_messages', arguments: {} })), /1\. 装修方案/);
    const { asked, given } = handed(site);
    assert.deepEqual([asked.slice(0, 5), given], [['m2', 'm3', 'm4', 'm2', 'm3'], ['m3']]);
    assert.deepEqual(site.retired.slice(0, 3).sort(), ['m2', 'm3', 'm4']);
    assert.equal(site.retired.filter((name) => name === 'm3').length, 1, '新换上的连得上，就留着');
  });

  it('几个请求同时问到同一台连不上的机器：都有答复，它只结束一次', async (t) => {
    const site = await startSite(t);
    await site.only();
    const headers = { 'x-mail-parcel': new Sealer(SECRET).seal('parcel', { base: '/163' }, 60) };
    const answers = await Promise.all([1, 2, 3].map(() => fetch(`${site.base}/api/m2`, { method: 'POST', headers })));
    assert.deepEqual(answers.map((answer) => [answer.status, answer.headers.get('x-mail-outcome')]), [[503, 'refused'], [503, 'refused'], [503, 'refused']]);
    assert.deepEqual(site.retired, ['m2']);
  });

  it('结束自己之前，先把答复给出去', () => {
    const at = (path: string): string => JSON.stringify(new URL(path, import.meta.url).href);
    const output = execFileSync(process.execPath, ['--input-type=module', '-e', `
      import { Sealer } from ${at('../src/auth/seal.ts')};
      import { createApp } from ${at('../src/http/app.ts')};
      const app = createApp({ env: { VERCEL: '1', QQMAIL_SECRET: '${SECRET}', QQMAIL_ALLOWED: '${TEST_USER_163}', MAIL163_IMAP_HOST: 'localhost', MAIL163_IMAP_PORT: '1' } });
      console.warn = () => {};
      process.once('uncaughtException', (error) => console.log(error.message));
      const headers = { 'x-mail-parcel': new Sealer('${SECRET}').seal('parcel', { base: '/163' }, 60) };
      const answer = await app.handle(new Request('https://x.vercel.app/api/m2', { method: 'POST', headers }));
      console.log(answer.status, answer.headers.get('x-mail-outcome'));
    `], { encoding: 'utf8' });
    assert.match(output, /^503 refused\nThis machine cannot reach the mail server\. Ending it so that a new one takes over\./);
  });

  it('哪台都连不上：照常说明原因；一恢复就能用', async (t) => {
    const site = await startSite(t);
    const { client } = await connect(`${site.base}/163`);
    await site.only();
    await client.callTool({ name: 'search_messages', arguments: {} });
    const result = await client.callTool({ name: 'search_messages', arguments: {} });
    assert.deepEqual([result.isError, /连不上邮件服务器（ECONNREFUSED）/.test(textOf(result))], [true, true]);
    assert.deepEqual(site.log.splice(0), ['m2 问', 'm3 问', 'm4 问', 'm2 问', 'm3 问', 'm4 问']);
    assert.deepEqual(await status(`${site.base}/163`), { ready: true, imap: false, smtp: true });
    assert.deepEqual(site.log.splice(0), ['m2 问', 'm3 问', 'm4 问'], '首页的检查谁都能打开，只问一遍');
    await status(`${site.base}/163`);
    assert.deepEqual(site.log, [], '一分钟内不重复问');
    await site.only('主');
    assert.match(textOf(await client.callTool({ name: 'search_messages', arguments: {} })), /1\. 装修方案/);
    assert.deepEqual(site.log, []);
  });

  it('都说连不上，自己再试却连上了：以后就自己办，不再问一圈', async (t) => {
    const site = await startSite(t);
    const { client } = await connect(`${site.base}/163`);
    await site.only();
    await client.callTool({ name: 'search_messages', arguments: {} });
    // 问完最后一台时，自己这台恢复了
    let asked = 0;
    site.fault = () => (++asked === 6 && void site.doors['主']!.set(true), false);
    assert.match(textOf(await client.callTool({ name: 'search_messages', arguments: {} })), /1\. 装修方案/);
    assert.deepEqual(handed(site), { asked: ['m2', 'm3', 'm4', 'm2', 'm3', 'm4'], given: [] });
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
    for (let n = 1; n <= 8; n++) assert.match(await attempt(`wrongwrongwrong${n}`), /没有接受这个邮箱和授权码/);
    site.log.length = 0;
    assert.match(await attempt('wrongwrongwrong9'), /试的次数太多了/);
    assert.deepEqual(site.log, []);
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
        const response = await fetch(`${site.base}/api/m2`, { method, headers: { ...(parcel ? { 'x-mail-parcel': parcel } : {}) } });
        assert.deepEqual([response.status, await response.json()], [404, { error: 'not_found' }], `${name} ${method}`);
      }
    }
    assert.equal(site.doors['m2']!.visits(), visits);
    const right = await fetch(`${site.base}/api/m2`, { method: 'POST', headers: { 'x-mail-parcel': seal(SECRET, { base: '/163' }) } });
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
