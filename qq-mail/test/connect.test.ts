import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import type { Server } from 'node:http';
import { after, before, describe, it } from 'node:test';
import { type App, createApp } from '../src/http/app.ts';
import { createNodeServer, visitorAddress } from '../src/http/node-adapter.ts';
import { ZipReader } from '../src/mime/zip.ts';
import { Browser, CHATGPT, CLAUDE, connect, hidden, openConsent, submit, textOf } from './support/claude.ts';
import { SECOND_CODE, SECOND_USER_163, TEST_CODE } from './support/dovecot.ts';
import { startEnv, type TestEnv } from './support/env.ts';
import { NETEASE_SERVER } from './support/flavours.ts';
import { sample } from './support/messages.ts';

const SETTINGS = { QQMAIL_SECRET: 'k7Qw9ZpL2mXc4VbN8sRt5YhJ3gFd6AeU', QQMAIL_ALLOWED: 'tester@qq.com, 10001, tester@163.com, second@163.com' };

let env: TestEnv;
let netease: TestEnv;
const running: { app: App; server: Server }[] = [];

/** 启动一个连着测试邮箱的云端服务，返回网址。 */
async function start(settings: NodeJS.ProcessEnv = SETTINGS): Promise<string> {
  const app = createApp({ env: settings, pools: [env.pool, netease.pool] });
  const server = createNodeServer(app);
  await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', resolve));
  running.push({ app, server });
  const address = server.address();
  return `http://localhost:${typeof address === 'object' && address ? address.port : 0}`;
}

const warning = (page: string): string => (/role="alert">(.*?)<\/div>/s.exec(page)?.[1] ?? '').replace(/<[^>]+>/g, ' ');

before(async () => {
  [env, netease] = await Promise.all([startEnv(), startEnv(NETEASE_SERVER)]);
  await env.deliver('INBOX', sample({ from: '老板 <boss@corp.example>', subject: '明天开会', text: '上午十点，带上报表。' }));
  await netease.deliver('INBOX', sample({ from: '老周 <zhou@163.com>', to: 'tester@163.com', subject: '装修方案', text: '图纸在附件里。' }));
  // 第二个 163 邮箱里的第一封信，编号和上面那封一模一样
  await netease.pool.run({ ...netease.account, address: SECOND_USER_163, authCode: SECOND_CODE }, { readOnly: false }, (client) =>
    client.append('INBOX', sample({ from: '小李 <li@163.com>', to: SECOND_USER_163, subject: '报销单', text: '请核对金额。' })));
});
after(async () => {
  for (const { server } of running) server.close(), server.closeAllConnections();
  await Promise.all([env.stop(), netease.stop()]);
});

describe('在 Claude 里点「连接」', () => {
  it('整个过程：注册 → 授权页 → 登录 → 回到 Claude → 读信', async () => {
    const base = await start();
    const { client, browser } = await connect(base);
    const { tools } = await client.listTools();
    assert.ok(tools.some((tool) => tool.name === 'create_draft'));
    assert.ok(!tools.some((tool) => tool.name === 'send_message'), '没勾选直接发送');
    assert.ok(!tools.some((tool) => tool.name === 'save_attachment'), '云端不能往用户电脑存文件');
    const found = textOf(await client.callTool({ name: 'search_messages', arguments: { query: '开会' } }));
    assert.match(found, /1\. 明天开会 {2}\[未读\]/);
    assert.equal(client.getServerVersion()?.title, 'QQ 邮箱');
    assert.equal(client.getServerVersion()?.icons?.[0]?.src, `${base}/icon.png`);

    // 凭据里看不到邮箱和授权码
    const { access_token, refresh_token, expires_in } = browser.saved!;
    assert.equal(expires_in, 3600);
    for (const token of [access_token, refresh_token!]) {
      assert.doesNotMatch(Buffer.from(token, 'base64url').toString('latin1'), new RegExp(`${TEST_CODE}|tester`));
    }
    await client.close();
  });

  it('勾选了什么就开放什么', async () => {
    const base = await start();
    const sender = await connect(base, { send: '1', organize: '', display_name: '小明<x>' });
    const names = (await sender.client.listTools()).tools.map((tool) => tool.name);
    assert.ok(names.includes('send_message') && !names.includes('create_draft'));
    await sender.client.callTool({ name: 'send_message', arguments: { to: ['a@qq.com'], subject: '你好', body: '在吗' } });
    assert.match(env.sent.at(-1)!.raw.toString(), /From: =\?UTF-8\?[BQ]\?.*\?= <tester@qq\.com>/i);
    await sender.client.close();
  });

  it('只粘贴了网站首页地址、或者末尾多了斜杠，也能连上', async () => {
    const base = await start();
    for (const path of ['', '/', '/mcp/']) {
      const { client } = await connect(base, {}, path);
      assert.ok((await client.listTools()).tools.length > 0, path);
      await client.close();
    }
  });

  it('访问凭据过期后自动续期，旧凭据换新凭据', async (t) => {
    const base = await start();
    const { client, browser } = await connect(base);
    const old = browser.saved!;
    t.mock.timers.enable({ apis: ['Date'], now: Date.now() + 2 * 3600_000 });
    assert.equal((await fetch(`${base}/mcp`, { method: 'POST', headers: { authorization: `Bearer ${old.access_token}` } })).status, 401);
    assert.match(textOf(await client.callTool({ name: 'list_folders', arguments: {} })), /邮箱：tester@qq\.com/);
    assert.notEqual(browser.saved!.access_token, old.access_token);
    assert.notEqual(browser.saved!.refresh_token, old.refresh_token);
    await client.close();
  });

  it('Claude Code 用本机地址，每次端口不同也能连；页面会提醒', async () => {
    const base = await start();
    const { page, response, browser } = await openConsent(`${base}/mcp`, new Browser('http://localhost:41234/callback'));
    assert.equal(response.status, 200);
    assert.match(page, /请求来自这台电脑上的程序（localhost:41234）/);
    assert.match(page, /比如 Claude Code 或 Codex/);
    assert.match(page, /<h2>允许这个程序做什么<\/h2>/);
    const other = new URL(browser.visited!);
    other.searchParams.set('redirect_uri', 'http://localhost:52345/callback');
    assert.equal((await fetch(other, { redirect: 'manual' })).status, 200);
    const moved = await submit(base, page, {});
    assert.match(moved.headers.get('location') ?? '', /^http:\/\/localhost:41234\/callback\?code=/);
  });
});

describe('在 ChatGPT 里点「连接」', () => {
  for (const callback of CHATGPT) {
    it(`整个过程，跳回 ${new URL(callback).pathname}`, async () => {
      const base = await start();
      const { client, page } = await connect(base, {}, '/mcp', new Browser(callback));
      assert.match(page, /请求来自 <b>chatgpt\.com<\/b>。只有你刚才在 ChatGPT 里点了「连接」/);
      assert.match(page, /<h2>允许 ChatGPT 做什么<\/h2>/);
      assert.doesNotMatch(page, /Claude/, '不提不相干的 Claude');
      assert.match(textOf(await client.callTool({ name: 'search_messages', arguments: { query: '开会' } })), /1\. 明天开会/);
      await client.close();
    });
  }

  it('写明能长期登录，否则 ChatGPT 过一小时就要重新连接', async () => {
    const base = await start();
    const metadata = (await (await fetch(`${base}/.well-known/oauth-authorization-server`)).json()) as Record<string, unknown>;
    assert.deepEqual(metadata.scopes_supported, ['offline_access']);
    // ChatGPT 看到这一项，才会用固定的那个回调，并核对跳回去时带的 iss
    assert.equal(metadata.authorization_response_iss_parameter_supported, true);
    assert.equal(metadata.issuer, base);
  });

  it('一次登记好几个地址时，只留下认识的', async () => {
    const base = await start();
    const response = await fetch(`${base}/register`, { method: 'POST', body: JSON.stringify({ redirect_uris: ['https://evil.example/cb', CHATGPT[1], 'https://chatgpt.com/other'] }) });
    assert.equal(response.status, 201);
    const { client_id, redirect_uris } = (await response.json()) as { client_id: string; redirect_uris: string[] };
    assert.deepEqual(redirect_uris, [CHATGPT[1]]);
    const authorize = (uri: string): Promise<Response> =>
      fetch(`${base}/authorize?${new URLSearchParams({ client_id, redirect_uri: uri, response_type: 'code', code_challenge: 'x'.repeat(43), code_challenge_method: 'S256' })}`, { redirect: 'manual' });
    assert.equal((await authorize(CHATGPT[1]!)).status, 200);
    for (const uri of ['https://evil.example/cb', 'https://chatgpt.com/connector/oauth/other']) assert.equal((await authorize(uri)).status, 400, uri);
  });

  interface Registered {
    client_id: string;
    client_secret?: string;
    client_secret_expires_at?: number;
    token_endpoint_auth_method: string;
  }
  const register = async (base: string, method: string, callback = CHATGPT[0]!): Promise<Registered> =>
    (await (await fetch(`${base}/register`, { method: 'POST', body: JSON.stringify({ client_name: 'ChatGPT', redirect_uris: [callback], token_endpoint_auth_method: method }) })).json()) as Registered;

  it('登记时要求哪种方式就答复哪种；说不用密钥，也给一个', async () => {
    const base = await start();
    for (const method of ['none', 'client_secret_post', 'client_secret_basic']) {
      const answer = await register(base, method);
      assert.equal(answer.token_endpoint_auth_method, method);
      assert.match(answer.client_secret ?? '', /^[\w-]{40,}$/, method);
      assert.equal(answer.client_secret_expires_at, 0);
    }
    assert.equal((await register(base, 'private_key_jwt')).token_endpoint_auth_method, 'none', '不支持的方式当作不用密钥');
    assert.equal((await register(base, 'none', CLAUDE)).client_secret, undefined, 'Claude 不需要，就不给');
  });

  it('换凭据时核对密钥，放在请求内容或请求头里都行', async () => {
    const base = await start();
    const verifier = 'v'.repeat(43);
    const authorize = async ({ client_id }: Registered): Promise<string> => {
      const query = { client_id, redirect_uri: CHATGPT[0]!, response_type: 'code', state: 's', scope: 'offline_access', resource: `${base}/mcp`, code_challenge: createHash('sha256').update(verifier).digest('base64url'), code_challenge_method: 'S256' };
      const page = await (await fetch(`${base}/authorize?${new URLSearchParams(query)}`)).text();
      return new URL((await submit(base, page, {})).headers.get('location')!).searchParams.get('code')!;
    };
    const token = async (fields: Record<string, string>, basic?: string): Promise<{ status: number; body: Record<string, string>; challenge: string | null }> => {
      const response = await fetch(`${base}/token`, { method: 'POST', body: new URLSearchParams(fields), headers: basic ? { authorization: `Basic ${Buffer.from(basic).toString('base64')}` } : {} });
      return { status: response.status, body: (await response.json()) as Record<string, string>, challenge: response.headers.get('www-authenticate') };
    };
    const exchange = (code: string): Record<string, string> => ({ grant_type: 'authorization_code', code, redirect_uri: CHATGPT[0]!, code_verifier: verifier, resource: `${base}/mcp` });

    // 说好不用密钥的：不带、带在内容里、带在请求头里，都能换到
    const open = await register(base, 'none');
    assert.equal((await token({ ...exchange(await authorize(open)), client_id: open.client_id })).status, 200);
    assert.equal((await token({ ...exchange(await authorize(open)), client_id: open.client_id, client_secret: open.client_secret! })).status, 200);
    assert.equal((await token(exchange(await authorize(open)), `${open.client_id}:${open.client_secret}`)).status, 200);

    // 说好用密钥的：没带、带错、带别人的，都不行
    const secret = await register(base, 'client_secret_post');
    const { client_id } = secret;
    const code = await authorize(secret);
    for (const wrong of [{}, { client_secret: 'x'.repeat(60) }, { client_secret: open.client_secret! }, { client_secret: client_id }] as Record<string, string>[]) {
      const { status, body, challenge } = await token({ ...exchange(code), client_id, ...wrong });
      assert.deepEqual([status, body.error], [401, 'invalid_client']);
      assert.match(challenge ?? '', /^Basic realm=/);
    }
    const good = await token({ ...exchange(code), client_id, client_secret: secret.client_secret! });
    assert.equal(good.status, 200);
    const refresh = { grant_type: 'refresh_token', refresh_token: good.body.refresh_token! };
    assert.equal((await token({ ...refresh, client_id })).status, 401);
    assert.equal((await token(refresh, `${client_id}:${secret.client_secret}`)).status, 200);
  });
});

/** 同一个网站里还有一个 163 邮箱的连接器，在 /163 下面。 */
describe('163 邮箱', () => {
  let site = '';
  let base = '';
  before(async () => {
    site = await start();
    base = `${site}/163`;
  });
  const ping = async (url: string, token: string): Promise<number> =>
    (await fetch(url, { method: 'POST', headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json', accept: 'application/json, text/event-stream' }, body: '{"jsonrpc":"2.0","id":1,"method":"ping"}' })).status;

  for (const [from, callback] of [['ChatGPT', CHATGPT[0]!], ['Claude', CLAUDE], ['Codex 这样的本机程序', 'http://127.0.0.1:41234/callback']] as const) {
    it(`在 ${from} 里连接：从头走到读信`, async () => {
      const { client, page } = await connect(base, { send: '1' }, '/mcp', new Browser(callback));
      assert.match(page, /<html lang="zh-CN" class="green">/);
      assert.match(page, /连接 163 邮箱/);
      assert.match(page, /不是网易、Anthropic 或 OpenAI 的官方页面/);
      assert.match(page, /action="\/163\/authorize"/);
      assert.doesNotMatch(page, /QQ (?:邮箱|号|密码|Mail)|腾讯|mail\.qq\.com/);
      assert.deepEqual([client.getServerVersion()?.name, client.getServerVersion()?.title, client.getServerVersion()?.icons?.[0]?.src], ['163-mail', '163 邮箱', `${base}/icon.png`]);
      assert.match(textOf(await client.callTool({ name: 'search_messages', arguments: { query: '装修' } })), /1\. 装修方案 {2}\[未读\]/);
      assert.match(textOf(await client.callTool({ name: 'check_connection', arguments: {} })), /^163 邮箱已经连上，可以正常使用。/);
      await client.close();
    });
  }

  it('没有凭据时，说明去哪里登录；几种找法都找得到', async () => {
    const read = async (path: string): Promise<Record<string, unknown>> => {
      const response = await fetch(`${site}${path}`);
      assert.equal(response.status, 200, path);
      return (await response.json()) as Record<string, unknown>;
    };
    const response = await fetch(`${base}/mcp`, { method: 'POST', body: '{}' });
    assert.equal(response.status, 401);
    assert.equal(response.headers.get('www-authenticate'), `Bearer resource_metadata="${site}/.well-known/oauth-protected-resource/163/mcp"`);
    for (const path of ['/.well-known/oauth-protected-resource/163/mcp', '/163/.well-known/oauth-protected-resource/mcp']) {
      const { resource, authorization_servers } = await read(path);
      assert.deepEqual([resource, authorization_servers], [`${base}/mcp`, [base]], path);
    }
    for (const path of ['/.well-known/oauth-authorization-server/163', '/163/.well-known/oauth-authorization-server', '/.well-known/openid-configuration/163', '/163/.well-known/openid-configuration', '/.well-known/oauth-authorization-server/163/mcp']) {
      const { issuer, authorization_endpoint, token_endpoint, registration_endpoint } = await read(path);
      assert.deepEqual([issuer, authorization_endpoint, token_endpoint, registration_endpoint], [base, `${base}/authorize`, `${base}/token`, `${base}/register`], path);
    }
    // QQ 邮箱那一份还和以前一样
    assert.equal((await read('/.well-known/oauth-authorization-server')).issuer, site);
    assert.equal((await read('/.well-known/oauth-protected-resource/mcp')).resource, `${site}/mcp`);
  });

  it('两个邮箱可以同时连着，凭据不能混用', async () => {
    const [qq, mail163] = [await connect(site), await connect(base)];
    const [qqToken, token163] = [qq.browser.saved!.access_token, mail163.browser.saved!.access_token];
    assert.deepEqual([await ping(`${site}/mcp`, qqToken), await ping(`${base}/mcp`, token163)], [200, 200]);
    assert.deepEqual([await ping(`${base}/mcp`, qqToken), await ping(`${site}/mcp`, token163)], [401, 401]);
    assert.match(textOf(await qq.client.callTool({ name: 'list_folders', arguments: {} })), /邮箱：tester@qq\.com/);
    assert.match(textOf(await mail163.client.callTool({ name: 'list_folders', arguments: {} })), /邮箱：tester@163\.com/);
    await Promise.all([qq.client.close(), mail163.client.close()]);
  });

  it('QQ 和两个 163 邮箱同时连着：名字、凭据、邮件编号都分得清', async () => {
    const urls = [site, base, `${base}/2`];
    const second = { address: SECOND_USER_163, auth_code: SECOND_CODE };
    const boxes = await Promise.all(urls.map((url, index) => connect(url, { send: '1', ...(index === 2 ? second : {}) }, '/mcp', new Browser(CHATGPT[1]))));
    assert.match(boxes[2]!.page, /<title>连接第 2 个 163 邮箱<\/title>[\s\S]*<h1>连接第 2 个 163 邮箱<\/h1>[\s\S]*action="\/163\/2\/authorize"/);
    const clients = boxes.map(({ client }) => client);
    assert.deepEqual(clients.map((client) => [client.getServerVersion()?.name, client.getServerVersion()?.title, client.getServerVersion()?.icons?.[0]?.src]), [
      ['qq-mail', 'QQ 邮箱', `${site}/icon.png`],
      ['163-mail', '163 邮箱', `${base}/icon.png`],
      ['163-mail-2', '163 邮箱 2', `${base}/2/icon.png`],
    ]);

    // AI 靠说明里的地址分清楚用哪一个
    const owners = ['QQ 邮箱（tester@qq.com）', '163 邮箱（tester@163.com）', '163 邮箱（second@163.com）'];
    for (const [index, client] of clients.entries()) {
      assert.ok(client.getInstructions()?.startsWith(`读写用户自己的 ${owners[index]}。`));
      const { tools } = await client.listTools();
      for (const name of ['search_messages', 'check_connection', 'create_draft', 'send_message']) assert.ok(tools.find((tool) => tool.name === name)?.description?.includes(owners[index]!), name);
    }

    // 凭据只能在自己的地址上用
    const tokens = boxes.map(({ browser }) => browser.saved!.access_token);
    const usable = await Promise.all(tokens.map((token) => Promise.all(urls.map((url) => ping(`${url}/mcp`, token)))));
    assert.deepEqual(usable, [[200, 401, 401], [401, 200, 401], [401, 401, 200]]);

    // 每个邮箱只看到自己的信；编号拿到别的邮箱去用，一定被拦下
    const found = await Promise.all(clients.map(async (client) => textOf(await client.callTool({ name: 'search_messages', arguments: {} }))));
    assert.deepEqual(found.map((text) => /1\. (\S+)/.exec(text)?.[1]), ['明天开会', '装修方案', '报销单']);
    for (const [index, text] of found.entries()) assert.ok(text.startsWith(`在 ${owners[index]}的「收件箱」：1 封`), text.slice(0, 60));
    const ids = found.map((text) => /id: (\S+)/.exec(text)![1]!);
    assert.equal(ids[1]!.split('.').slice(1).join('.'), ids[2]!.split('.').slice(1).join('.'), '两个 163 邮箱的编号只差一个标记');
    for (const [from, id] of ids.entries()) {
      for (const [to, client] of clients.entries()) {
        const answer = textOf(await client.callTool({ name: 'get_message', arguments: { id } }));
        assert.match(answer, from === to ? /邮件原文/ : new RegExp(`^这是另一个邮箱的邮件编号，不能用在 ${owners[to]}里`), `${from} → ${to}`);
      }
    }
    const trashed = textOf(await clients[1]!.callTool({ name: 'trash_messages', arguments: { ids: [ids[2]!] } }));
    assert.match(trashed, /^这是另一个邮箱的邮件编号/);
    assert.match(textOf(await clients[1]!.callTool({ name: 'search_messages', arguments: {} })), /1\. 装修方案/, '没有误删');

    // 用哪个邮箱发，就从哪个地址出去，结果里也写明
    const sent = textOf(await clients[2]!.callTool({ name: 'send_message', arguments: { to: ['a@example.com'], subject: '你好', body: '在吗' } }));
    assert.match(sent, /^已从 second@163\.com 发出。/);
    assert.deepEqual([netease.sent.at(-1)!.from, /^From: .*$/m.exec(netease.sent.at(-1)!.raw.toString())?.[0].trim()], ['second@163.com', 'From: second@163.com']);
    await Promise.all(clients.map((client) => client.close()));
  });

  it('第 2 到第 9 个各有各的地址；别的数字不算', async () => {
    const read = async (path: string): Promise<Record<string, unknown>> => (await (await fetch(`${site}${path}`)).json()) as Record<string, unknown>;
    for (const [path, name] of [['/163/2', '163 邮箱 2'], ['/163/9', '163 邮箱 9'], ['/3', 'QQ 邮箱 3']] as const) {
      const own = `${site}${path}`;
      const response = await fetch(`${own}/mcp`, { method: 'POST', body: '{}' });
      assert.deepEqual([response.status, response.headers.get('www-authenticate')], [401, `Bearer resource_metadata="${site}/.well-known/oauth-protected-resource${path}/mcp"`]);
      for (const place of [`/.well-known/oauth-protected-resource${path}/mcp`, `${path}/.well-known/oauth-protected-resource/mcp`]) {
        assert.deepEqual(await read(place), { resource: `${own}/mcp`, resource_name: name, authorization_servers: [own], bearer_methods_supported: ['header'] }, place);
      }
      for (const place of [`/.well-known/oauth-authorization-server${path}`, `${path}/.well-known/oauth-authorization-server`, `/.well-known/openid-configuration${path}`]) {
        const { issuer, authorization_endpoint, token_endpoint, registration_endpoint } = await read(place);
        assert.deepEqual([issuer, authorization_endpoint, token_endpoint, registration_endpoint], [own, `${own}/authorize`, `${own}/token`, `${own}/register`], place);
      }
    }
    for (const path of ['/163/0/mcp', '/163/1/mcp', '/163/10/mcp', '/163/22/mcp', '/163/2x/mcp', '/163/2/2/mcp', '/1/mcp', '/10/mcp', '/163/1', '/0']) {
      assert.equal((await fetch(`${site}${path}`, { method: 'POST', body: '{}' })).status, 404, path);
    }
  });

  it('第二个邮箱的说明页：名字和地址都是它自己的，从第一个的页面能点过来', async () => {
    const [first, second, last, qq] = await Promise.all([base, `${base}/2`, `${base}/9`, `${site}/2`].map(async (url) => (await fetch(url)).text()));
    assert.match(first!, /还有别的 163 邮箱？一个地址只连一个邮箱，<a href="\/163\/2">第 2 个用这个地址<\/a>。/);
    assert.ok(second!.includes(`id="url">${base}/2/mcp<`));
    assert.match(second!, /<h1>163 邮箱连接器<span class="whole">（第 2 个）<\/span><\/h1>[\s\S]*<a href="\/163\/3">第 3 个用这个地址<\/a>[\s\S]*名字填「163 邮箱 2」[\s\S]*弹出「连接第 2 个 163 邮箱」的页面[\s\S]*「检查一下 163 邮箱 2 连上了吗」[\s\S]*名字填 <code>163-mail-2<\/code>/);
    assert.match(second!, /<a href="\/163" aria-current="true">163 邮箱<\/a>/);
    assert.doesNotMatch(last!, /个用这个地址/);
    assert.match(qq!, /<h1>QQ 邮箱连接器<span class="whole">（第 2 个）<\/span><\/h1>[\s\S]*名字填 <code>qq-mail-2<\/code>/);
    assert.deepEqual([first, second, last, qq].map((page) => page!.includes('plugin.zip')), [false, false, false, false], '插件里写死了第一个 QQ 邮箱的地址');
    assert.equal((await fetch(`${site}/2/plugin.zip`)).status, 404);
  });

  it('填错时说的是 163 邮箱；QQ 邮箱的地址不会拿去登录', async () => {
    const { page } = await openConsent(`${base}/mcp`);
    const logins = [env.proxy.logins, netease.proxy.logins];
    const cases: [Record<string, string>, RegExp][] = [
      [{ address: 'tester@qq.com' }, /这是 QQ 邮箱的地址，这里只能连接 163 邮箱/],
      [{ address: '12345678@163.com' }, /不在允许名单里/],
      [{ auth_code: '我的密码!' }, /在 163 邮箱设置里生成，不是邮箱密码/],
    ];
    for (const [fields, expected] of cases) assert.match(warning(await (await submit(base, page, fields)).text()), expected);
    assert.deepEqual([env.proxy.logins, netease.proxy.logins], logins);
    const wrong = warning(await (await submit(base, page, { auth_code: 'Wrong2wrong3wron' })).text());
    assert.match(wrong, /163 邮箱没有接受这个邮箱和授权码[\s\S]*「IMAP\/SMTP服务」要保持开启[\s\S]*半年[\s\S]*163 邮箱返回的原话[\s\S]*Login error/);
    assert.doesNotMatch(wrong, /QQ/);
  });

  it('从哪个邮箱的授权页打开，就只能在那一页提交', async () => {
    const [qq, mail163] = [await openConsent(`${site}/mcp`), await openConsent(`${base}/mcp`)];
    assert.match(await (await submit(base, qq.page, {})).text(), /页面过期了/);
    assert.match(await (await submit(site, mail163.page, {})).text(), /页面过期了/);
    // 换凭据时也要对得上
    const code = new URL((await submit(base, mail163.page, {})).headers.get('location')!).searchParams.get('code')!;
    const exchange = await fetch(`${base}/token`, { method: 'POST', body: new URLSearchParams({ grant_type: 'authorization_code', code, client_id: mail163.browser.info!.client_id, redirect_uri: CLAUDE, code_verifier: mail163.browser.verifier, resource: `${site}/mcp` }) });
    assert.deepEqual([exchange.status, ((await exchange.json()) as { error: string }).error], [400, 'invalid_target']);
  });

  it('首页：两个邮箱能来回切换，各有各的地址和图标', async () => {
    const [qq, mail163] = await Promise.all([site, base].map(async (url) => (await fetch(url)).text()));
    assert.ok(mail163!.includes(`id="url">${base}/mcp<`) && qq!.includes(`id="url">${site}/mcp<`));
    assert.match(mail163!, /<a href="\/">QQ 邮箱<\/a><a href="\/163" aria-current="page">163 邮箱<\/a>/);
    assert.match(qq!, /<a href="\/" aria-current="page">QQ 邮箱<\/a><a href="\/163">163 邮箱<\/a>/);
    assert.match(mail163!, /收信服务器 [\s\S]*fetch\('\/163\/status'\)/);
    assert.deepEqual([/plugin\.zip/.test(mail163!), /plugin\.zip/.test(qq!)], [false, true]);
    assert.equal((await fetch(`${base}/plugin.zip`)).status, 404);
    assert.deepEqual(await (await fetch(`${base}/status`)).json(), { ready: true, imap: true, smtp: true });
    const icons = await Promise.all([site, base].map(async (url) => Buffer.from(await (await fetch(`${url}/icon.png`)).arrayBuffer())));
    assert.ok(icons.every((icon) => icon.subarray(1, 4).toString() === 'PNG') && !icons[0]!.equals(icons[1]!));
    // 只是开头像的不算
    for (const path of ['/1634', '/163x/mcp', '/mcp/163', '/.well-known/163']) assert.equal((await fetch(`${site}${path}`)).status, 404, path);
  });
});

describe('授权页', () => {
  let base = '';
  before(async () => {
    base = await start({ ...SETTINGS, QQMAIL_ALLOWED: 'tester@qq.com, second@foxmail.com, 10001' });
  });

  it('写清楚是谁在请求、去向哪里，网页自身不能被嵌套', async () => {
    const { page, response } = await openConsent(`${base}/mcp`);
    assert.match(page, /请求来自 <b>claude\.ai<\/b>/);
    assert.match(page, /只有你刚才在 Claude 里点了「连接」/);
    assert.match(page, /不是腾讯、Anthropic 或 OpenAI 的官方页面/);
    const policy = response.headers.get('content-security-policy') ?? '';
    assert.match(policy, /default-src 'none'/);
    assert.match(policy, /frame-ancestors 'none'/);
    assert.equal(response.headers.get('cache-control'), 'no-store');
    assert.doesNotMatch(page, /https?:\/\/(?!claude\.ai|mail\.qq\.com|help\.mail\.qq\.com)[a-z]/, '不加载外部资源');
  });

  it('填错时说明是哪里错，保留已填内容，但不回显授权码', async () => {
    const { page } = await openConsent(`${base}/mcp`);
    const cases: [Record<string, string>, RegExp][] = [
      [{ address: '' }, /请填写 QQ 邮箱地址/],
      [{ address: 'someone@gmail.com' }, /只能连接 QQ 个人邮箱/],
      [{ address: 'other@qq.com' }, /不在允许名单里/],
      [{ auth_code: '我的密码!' }, /这不像授权码/],
      [{ auth_code: 'wrongwrongwr' }, /没有接受这个邮箱和授权码[\s\S]*你填的是 12 位[\s\S]*QQ 邮箱返回的原话[\s\S]*Login fail/],
    ];
    for (const [fields, expected] of cases) {
      const response = await submit(base, page, { display_name: '小明"><script>', send: '1', ...fields });
      const answer = await response.text();
      assert.equal(response.status, 400);
      assert.match(warning(answer), expected);
      assert.match(answer, /name="send" value="1" checked/);
      assert.doesNotMatch(answer, /小明"><script>/);
      assert.ok(!answer.includes(fields.auth_code ?? TEST_CODE), '不能回显授权码');
      assert.ok(hidden(answer), '可以直接改了再提交');
    }
  });

  it('只填 QQ 号、授权码带空格也行；foxmail 地址也行', async () => {
    const { page } = await openConsent(`${base}/mcp`);
    const spaced = await submit(base, page, { address: ' Tester@QQ.com ', auth_code: 'abcd efgh ijkl mnop' });
    assert.equal(spaced.status, 303);
    const fox = await submit(base, page, { address: 'second@foxmail.com', auth_code: 'ponmlkjihgfedcba' });
    assert.equal(fox.status, 303);
    const number = await submit(base, page, { address: '10001', auth_code: 'abcdefghijklmnop' });
    assert.match(await number.text(), /value="10001@qq\.com"/);
  });

  it('点取消会回到 Claude 并说明', async () => {
    const { page } = await openConsent(`${base}/mcp`);
    const response = await submit(base, page, { action: 'cancel' });
    const location = new URL(response.headers.get('location')!);
    assert.equal(location.searchParams.get('error'), 'access_denied');
    assert.equal(location.searchParams.get('state'), 'state-123');
    assert.equal(location.searchParams.get('code'), null);
  });

  it('别的网站提交、页面放太久、内容被改过，都不处理', async (t) => {
    const { page } = await openConsent(`${base}/mcp`);
    assert.equal((await submit(base, page, {}, { origin: 'https://evil.example' })).status, 403);
    const sealed = hidden(page);
    const changed = `${sealed.slice(0, 60)}${sealed[60] === 'A' ? 'B' : 'A'}${sealed.slice(61)}`;
    assert.match(await (await submit(base, page, { request: changed })).text(), /页面过期了/);
    t.mock.timers.enable({ apis: ['Date'], now: Date.now() + 31 * 60_000 });
    assert.match(await (await submit(base, page, {})).text(), /页面过期了/);
  });

  it('反复试错会停下来', async () => {
    const own = await start();
    const { page } = await openConsent(`${own}/mcp`);
    const logins = env.proxy.logins;
    let answer = '';
    for (let i = 0; i < 12; i++) answer = await (await submit(own, page, { auth_code: `wrongwrongwron${String.fromCharCode(97 + i)}x` })).text();
    assert.match(warning(answer), /试的次数太多了/);
    assert.ok(env.proxy.logins - logins <= 8, `实际登录 ${env.proxy.logins - logins} 次`);
    assert.match(warning(await (await submit(own, page, {})).text()), /试的次数太多了/);
  });

  it('陌生人乱试，不会把名单里的人也挡在外面', async () => {
    const own = await start();
    const { page } = await openConsent(`${own}/mcp`);
    let answer = '';
    for (let i = 0; i < 25; i++) answer = await (await submit(own, page, { address: `${20_000 + i}@qq.com` })).text();
    assert.match(warning(answer), /试的次数太多了/);
    assert.equal((await submit(own, page, {})).status, 303);
  });

  it('前面有一层负责 https 的程序时，按真正的访问者限制次数，外人没法冒充', () => {
    const cases: [string | undefined, string | undefined, string][] = [
      ['203.0.113.5', '198.51.100.7', '203.0.113.5'],
      ['::ffff:172.18.0.1', '198.51.100.7', '198.51.100.7'],
      ['127.0.0.1', '8.8.8.8, 198.51.100.7', '198.51.100.7'],
      ['127.0.0.1', '9.9.9.9, 203.0.113.5:51234', '203.0.113.5'],
      ['10.0.0.2', '9.9.9.9, [2001:db8::7]:443', '2001:db8::7'],
      ['::1', '9.9.9.9, unknown', '::1'],
      ['10.0.0.2', '9.9.9.9, ', '10.0.0.2'],
      ['192.168.1.9', undefined, '192.168.1.9'],
      [undefined, '198.51.100.7', 'unknown'],
    ];
    for (const [direct, forwarded, expected] of cases) assert.equal(visitorAddress(direct, forwarded), expected, `${direct} ${forwarded}`);
  });

  it('开放直接发送时，也会验证能不能登录发信服务器', async () => {
    const { page } = await openConsent(`${base}/mcp`);
    const answer = (send: string): Promise<Response> => submit(base, page, { address: 'second@foxmail.com', auth_code: 'ponmlkjihgfedcba', send });
    env.smtp.rejectLogin = true;
    try {
      const response = await answer('1');
      assert.equal(response.status, 400);
      assert.match(warning(await response.text()), /没有接受这个邮箱和授权码/);
      assert.equal((await answer('')).status, 303, '不开放发送，就不用登录发信服务器');
    } finally {
      env.smtp.rejectLogin = false;
    }
    assert.equal((await answer('1')).status, 303);
  });
});

describe('拦住不该进来的', () => {
  it('只允许跳回 Claude、ChatGPT 或本机程序', async () => {
    const base = await start();
    const register = (uri: string): Promise<Response> => fetch(`${base}/register`, { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ redirect_uris: [uri] }) });
    const refused = ['https://evil.example/cb', 'https://claude.ai.evil.example/api/mcp/auth_callback', 'https://claude.ai/other', 'http://localhost.evil.example/cb', 'http://user@localhost/cb', 'https://localhost/cb', 'javascript:alert(1)', 'claude://x', ''];
    const fakeChatGpt = ['https://chatgpt.com/', 'https://chatgpt.com/connector/oauth/', 'https://chatgpt.com/connector/oauth/a/b', 'https://chatgpt.com/connector/oauth/a?next=x', 'https://chatgpt.com/connector/oauth/a#x', 'https://chatgpt.com/connector/oauth/%2e%2e', 'https://chatgpt.com/connector/oauth/a\n', 'https://chatgpt.com/connector_platform_oauth_redirect/', 'http://chatgpt.com/connector/oauth/a', 'https://user@chatgpt.com/connector/oauth/a', 'https://chatgpt.com:444/connector/oauth/a', 'https://www.chatgpt.com/connector/oauth/a', 'https://chatgpt.com.evil.example/connector/oauth/a', 'https://evil.example/connector_platform_oauth_redirect'];
    for (const uri of [...refused, ...fakeChatGpt]) {
      const response = await register(uri);
      assert.equal(response.status, 400, uri);
      assert.equal(((await response.json()) as { error: string }).error, 'invalid_redirect_uri');
    }
    // 说清楚拒绝的是哪个地址，但不带参数
    const { error_description } = (await (await register('https://evil.example/cb?secret=1')).json()) as { error_description: string };
    assert.match(error_description, /Got: https:\/\/evil\.example\/cb\?…$/);
    const { client_id } = (await (await register(CLAUDE)).json()) as { client_id: string };
    const authorize = new URL(`${base}/authorize`);
    authorize.search = new URLSearchParams({ client_id, redirect_uri: 'http://localhost:1/cb', response_type: 'code', code_challenge: 'x'.repeat(43), code_challenge_method: 'S256' }).toString();
    const response = await fetch(authorize, { redirect: 'manual' });
    assert.equal(response.status, 400);
    assert.match(await response.text(), /跳转地址不对，已经拦下/);
    authorize.searchParams.set('client_id', 'made-up');
    assert.match(await (await fetch(authorize)).text(), /连接信息不对或已经失效/);
  });

  it('没有 PKCE、资源不对时带着错误跳回去', async () => {
    const base = await start();
    const { browser } = await openConsent(`${base}/mcp`);
    for (const [key, value, error] of [['code_challenge_method', 'plain', 'invalid_request'], ['resource', 'https://other.example/mcp', 'invalid_target'], ['response_type', 'token', 'unsupported_response_type']] as const) {
      const url = new URL(browser.visited!);
      url.searchParams.set(key, value);
      const location = new URL((await fetch(url, { redirect: 'manual' })).headers.get('location')!);
      assert.equal(location.searchParams.get('error'), error);
      assert.equal(location.searchParams.get('state'), 'state-123');
    }
  });

  it('授权码只能用一次，换凭据时核对 PKCE、客户端和跳转地址', async () => {
    const base = await start();
    const { browser, page } = await openConsent(`${base}/mcp`);
    const code = new URL((await submit(base, page, {})).headers.get('location')!).searchParams.get('code')!;
    const good = { grant_type: 'authorization_code', code, client_id: browser.info!.client_id, redirect_uri: CLAUDE, code_verifier: browser.verifier, resource: `${base}/mcp` };
    const exchange = async (change: Record<string, string>): Promise<[number, string]> => {
      const response = await fetch(`${base}/token`, { method: 'POST', body: new URLSearchParams({ ...good, ...change }) });
      const body = (await response.json()) as { error?: string };
      return [response.status, body.error ?? 'ok'];
    };
    const other = (await (await fetch(`${base}/register`, { method: 'POST', body: JSON.stringify({ redirect_uris: [CLAUDE, 'http://localhost/cb'] }) })).json()) as { client_id: string };
    assert.deepEqual(await exchange({ code_verifier: 'a'.repeat(43) }), [400, 'invalid_grant']);
    assert.deepEqual(await exchange({ client_id: other.client_id }), [400, 'invalid_grant']);
    assert.deepEqual(await exchange({ client_id: 'x' }), [401, 'invalid_client']);
    assert.deepEqual(await exchange({ redirect_uri: 'http://localhost/cb' }), [400, 'invalid_grant']);
    assert.deepEqual(await exchange({ resource: 'https://other.example/mcp' }), [400, 'invalid_target']);
    assert.deepEqual(await exchange({ grant_type: 'password' }), [400, 'unsupported_grant_type']);
    assert.deepEqual(await exchange({}), [200, 'ok']);
    assert.deepEqual(await exchange({}), [400, 'invalid_grant']);
  });

  it('凭据不能混用；换了密钥、换了网址、移出名单后立刻失效', async () => {
    const base = await start();
    const { client, browser } = await connect(base);
    await client.close();
    const { access_token, refresh_token } = browser.saved!;
    const call = async (url: string, token: string): Promise<number> => (await fetch(`${url}/mcp`, { method: 'POST', headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json', accept: 'application/json, text/event-stream' }, body: '{"jsonrpc":"2.0","id":1,"method":"ping"}' })).status;
    assert.equal(await call(base, access_token), 200);
    assert.equal(await call(base, refresh_token!), 401, '续期凭据不能当访问凭据');
    assert.equal(await call(await start(), access_token), 401, '另一个网址');

    const fixed = { ...SETTINGS, QQMAIL_PUBLIC_URL: base };
    assert.equal(await call(await start(fixed), access_token), 200, '同一个网址、同一把密钥');
    assert.equal(await call(await start({ ...fixed, QQMAIL_SECRET: 'Z9xYw8vUt7sRq6pOn5mLk4jIh3gFe2dC' }), access_token), 401);
    const removed = await start({ ...fixed, QQMAIL_ALLOWED: '10001' });
    assert.equal(await call(removed, access_token), 401);
    const refresh = await fetch(`${removed}/token`, { method: 'POST', body: new URLSearchParams({ grant_type: 'refresh_token', refresh_token: refresh_token!, client_id: browser.info!.client_id }) });
    assert.deepEqual([refresh.status, ((await refresh.json()) as { error: string }).error], [400, 'invalid_grant']);
  });

  it('没有凭据时告诉 Claude 去哪里登录', async () => {
    const base = await start();
    const response = await fetch(`${base}/mcp`, { method: 'POST', body: '{}' });
    assert.equal(response.status, 401);
    assert.equal(response.headers.get('www-authenticate'), `Bearer resource_metadata="${base}/.well-known/oauth-protected-resource/mcp"`);
    const metadata = (await (await fetch(`${base}/.well-known/oauth-protected-resource/mcp`)).json()) as { resource: string; authorization_servers: string[] };
    assert.equal(metadata.resource, `${base}/mcp`);
    assert.deepEqual(metadata.authorization_servers, [base]);
    for (const method of ['GET', 'DELETE']) assert.equal((await fetch(`${base}/mcp`, { method })).status, 401);
  });

  it('太大的、写错的请求直接拒绝', async () => {
    const base = await start();
    const { client, browser } = await connect(base);
    await client.close();
    const headers = { authorization: `Bearer ${browser.saved!.access_token}`, 'content-type': 'application/json', accept: 'application/json, text/event-stream' };
    assert.equal((await fetch(`${base}/mcp`, { method: 'POST', headers, body: '{坏的' })).status, 400);
    assert.equal((await fetch(`${base}/mcp`, { method: 'POST', headers, body: ' '.repeat(4_100_000) })).status, 413);
    assert.equal((await fetch(`${base}/token`, { method: 'POST', body: 'x'.repeat(70_000) })).status, 413);
    assert.equal((await fetch(`${base}/register`, { method: 'POST', body: '不是 JSON' })).status, 400);
    for (const method of ['GET', 'DELETE']) assert.equal((await fetch(`${base}/mcp`, { method, headers })).status, 405);
    assert.equal((await fetch(`${base}/.env`)).status, 404);
    assert.equal((await fetch(`${base}/token`)).status, 405);
  });
});

describe('首页和设置', () => {
  it('设置没填时说明缺什么，其他地址都不工作', async () => {
    const base = await start({});
    const page = await (await fetch(`${base}/`)).text();
    assert.match(page, /还差一步/);
    assert.match(page, /QQMAIL_SECRET/);
    assert.match(page, /QQMAIL_ALLOWED/);
    for (const path of ['/authorize', '/.well-known/oauth-authorization-server', '/plugin.zip']) assert.equal((await fetch(`${base}${path}`)).status, 503, path);
    for (const path of ['/mcp', '/token', '/register', '/authorize']) assert.equal((await fetch(`${base}${path}`, { method: 'POST' })).status, 503, path);
    assert.match(await (await fetch(`${await start({ ...SETTINGS, QQMAIL_SECRET: 'a'.repeat(40) })}/`)).text(), /太简单了/);
    assert.match(await (await fetch(`${await start({ QQMAIL_SECRET: SETTINGS.QQMAIL_SECRET })}/`)).text(), /还没有设置 QQMAIL_ALLOWED/);
  });

  it('首页给出连接地址，能检查邮件服务器通不通', async () => {
    const base = await start();
    const response = await fetch(`${base}/`);
    assert.equal(response.status, 200);
    const page = await response.text();
    assert.ok(page.includes(`${base}/mcp`));
    assert.match(page, /<h2>加进 Claude<\/h2>[\s\S]*<h2>加进 ChatGPT<\/h2>/);
    assert.deepEqual(await (await fetch(`${base}/status`)).json(), { ready: true, imap: true, smtp: true });
    const icon = await fetch(`${base}/icon.png`);
    assert.equal(icon.headers.get('content-type'), 'image/png');
    assert.equal((await fetch(`${base}/`, { method: 'HEAD' })).status, 200);
  });

  it('从 Vercel 的临时网址进来，也显示正式网址', async () => {
    const vercel = { ...SETTINGS, VERCEL: '1', VERCEL_PROJECT_PRODUCTION_URL: 'my-mail.vercel.app' };
    const base = await start(vercel);
    assert.match(await (await fetch(`${base}/`)).text(), /id="url">https:&#47;&#47;my-mail\.vercel\.app&#47;mcp<|id="url">https:\/\/my-mail\.vercel\.app\/mcp</);
    // 登录流程仍按实际访问的网址走，自己绑的域名也能用
    const { client } = await connect(base);
    await client.close();
  });

  it('还没认领的临时网站，按访问者用的网址显示', async () => {
    const base = await start({ ...SETTINGS, VERCEL: '1', VERCEL_PROJECT_PRODUCTION_URL: 'some-name.tmp.now' });
    const page = await (await fetch(`${base}/`)).text();
    assert.ok(page.includes(`${base}/mcp`));
    assert.ok(!page.includes('tmp.now'));
  });

  it('下载的插件里已经填好这个网站的地址', async () => {
    const base = await start({ ...SETTINGS, QQMAIL_PUBLIC_URL: 'https://mail.example.com/' });
    const bytes = Buffer.from(await (await fetch(`${base}/plugin.zip`)).arrayBuffer());
    const zip = new ZipReader(bytes);
    const files = ['.claude-plugin/icon.png', '.claude-plugin/plugin.json', '.mcp.json', 'LICENSE', 'README.md', 'skills/qq-mail/SKILL.md'];
    assert.deepEqual(zip.names().sort(), files.map((name) => name.toLowerCase()));
    for (const name of files) assert.ok(bytes.includes(name), name);
    assert.deepEqual(JSON.parse(zip.text('.mcp.json') ?? ''), { mcpServers: { 'qq-mail': { type: 'http', url: 'https://mail.example.com/mcp' } } });
  });
});
