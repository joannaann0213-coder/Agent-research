import assert from 'node:assert/strict';
import { type ChildProcess, fork, spawn } from 'node:child_process';
import { mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join, sep } from 'node:path';
import { after, before, describe, it } from 'node:test';
import { setTimeout as sleep } from 'node:timers/promises';
import { fileURLToPath } from 'node:url';
import { Client } from '@modelcontextprotocol/sdk/client/index.js';
import { StdioClientTransport } from '@modelcontextprotocol/sdk/client/stdio.js';
import type { Transport } from '@modelcontextprotocol/sdk/shared/transport.js';
import { getMcpConfigForManifest, unpackExtension } from '@anthropic-ai/mcpb';
import { VERSION } from '../src/constants.ts';
import { HELPERS } from '../src/http/relay.ts';
import { ZipReader } from '../src/mime/zip.ts';
import { BRANCH } from '../src/plugin/content.ts';
import { connect, textOf } from './support/claude.ts';
import { freePort, TEST_CODE, TEST_USER, TEST_USER_163 } from './support/dovecot.ts';
import { startEnv, type TestEnv } from './support/env.ts';
import { NETEASE_SERVER } from './support/flavours.ts';
import { sample } from './support/messages.ts';
import { makePdf } from './support/pdf.ts';

/** 测的是打包好的成品（plugin/、desktop/、cloud/），不是源代码。改了代码要先 npm run build。 */

const at = (path: string): string => fileURLToPath(new URL(`../${path}`, import.meta.url));
const NODE = process.env.TEST_NODE ?? process.execPath;

let env: TestEnv;
let folder = '';
let mail: Record<string, string> = {};

before(async () => {
  env = await startEnv();
  folder = mkdtempSync(join(tmpdir(), 'qq-mail-package-'));
  mail = {
    PATH: process.env.PATH ?? '',
    HOME: folder,
    NODE_EXTRA_CA_CERTS: env.certs.caFile,
    QQMAIL_IMAP_HOST: 'localhost',
    QQMAIL_IMAP_PORT: String(env.endpoints.imapPort),
    QQMAIL_SMTP_HOST: 'localhost',
    QQMAIL_SMTP_PORT: String(env.endpoints.smtpPort),
  };
  await env.deliver('INBOX', sample({ from: '老板 <boss@corp.example>', subject: '明天开会', text: '上午十点', attachments: [{ name: '议程.txt', type: 'text/plain', content: Buffer.from('一、开场') }, { name: '发票.pdf', type: 'application/pdf', content: makePdf([[[60, 700, '电子发票'], [200, 700, '¥350.00']]]) }] }));
});
after(async () => {
  await env.stop();
  rmSync(folder, { recursive: true, force: true });
});

async function startLocal(settings: Record<string, string>): Promise<{ client: Client; transport: StdioClientTransport; stderr: () => string }> {
  const transport = new StdioClientTransport({ command: NODE, args: [at('plugin/server/index.mjs')], env: { ...mail, ...settings }, stderr: 'pipe' });
  let errors = '';
  transport.stderr?.on('data', (chunk: Buffer) => (errors += chunk.toString()));
  const client = new Client({ name: 'test', version: '1' });
  await client.connect(transport);
  return { client, transport, stderr: () => errors };
}

describe('本机版（插件和桌面扩展共用的程序）', () => {
  it('填好设置后能读信、存附件；没允许时不能直接发送', async () => {
    const { client, transport, stderr } = await startLocal({ QQMAIL_ADDRESS: TEST_USER, QQMAIL_AUTH_CODE: TEST_CODE, QQMAIL_NAME: '${user_config.display_name}', QQMAIL_ALLOW_SEND: 'false' });
    assert.equal(client.getServerVersion()?.version, VERSION);
    const names = (await client.listTools()).tools.map((tool) => tool.name);
    assert.ok(names.includes('create_draft') && names.includes('save_attachment') && !names.includes('send_message'));
    const found = textOf(await client.callTool({ name: 'search_messages', arguments: {} }));
    assert.match(found, /1\. 明天开会/);
    const id = /id: (\S+)/.exec(found)?.[1];
    assert.match(textOf(await client.callTool({ name: 'get_attachment', arguments: { message_id: id, attachment: '发票.pdf' } })), /【第 1 页】\n电子发票 +¥350\.00/);
    const saved = textOf(await client.callTool({ name: 'save_attachment', arguments: { message_id: id, attachment: '议程.txt' } }));
    assert.ok(saved.endsWith(join(folder, 'Downloads', '议程.txt')), saved);
    assert.equal(readFileSync(join(folder, 'Downloads', '议程.txt'), 'utf8'), '一、开场');

    // 关掉 Claude 后程序要自己退出，不能留在后台
    const { pid } = transport;
    await client.close();
    for (let i = 0; i < 50 && alive(pid); i++) await sleep(100);
    assert.equal(alive(pid), false);
    assert.equal(stderr(), '');
  });

  it('允许发送后能发出去', async () => {
    const { client } = await startLocal({ QQMAIL_ADDRESS: TEST_USER, QQMAIL_AUTH_CODE: TEST_CODE, QQMAIL_NAME: '小明', QQMAIL_ALLOW_SEND: 'true' });
    assert.match(textOf(await client.callTool({ name: 'send_message', arguments: { to: ['a@qq.com'], subject: '你好', body: '在吗' } })), /^已从 tester@qq\.com 发出。/);
    assert.equal(env.sent.length, 1);
    await client.close();
  });

  it('信正在发时关掉 Claude，会收好尾再退出', async () => {
    const { client, transport } = await startLocal({ QQMAIL_ADDRESS: TEST_USER, QQMAIL_AUTH_CODE: TEST_CODE, QQMAIL_ALLOW_SEND: 'true' });
    const { length } = env.sent;
    env.proxy.options.delayMs = 60;
    const task = client.callTool({ name: 'send_message', arguments: { to: ['a@qq.com'], subject: '关掉之前', body: '在吗' } }).catch(() => {});
    while (env.sent.length === length) await sleep(5);
    const { pid } = transport;
    await client.close();
    await task;
    for (let i = 0; i < 50 && alive(pid); i++) await sleep(100);
    env.proxy.options.delayMs = 0;
    await env.direct.mailboxOpen('Sent Messages');
    const saved = await env.direct.fetchAll('1:*', { envelope: true });
    assert.ok(saved.some((message) => message.envelope?.subject === '关掉之前'));
  });

  it('连不上时：电脑上请用户检查网络和 VPN，云端会话里说明要换个地方用', async () => {
    const settings = { QQMAIL_ADDRESS: TEST_USER, QQMAIL_AUTH_CODE: TEST_CODE, QQMAIL_IMAP_PORT: '1' };
    for (const [extra, expected] of [[{}, /✗ 登录：连不上邮件服务器（\w+）。请检查网络，稍后再试。开着 VPN 或代理的话，让 qq.com 直接连接（不走代理）再试。\n/], [{ CLAUDE_CODE_REMOTE: 'true' }, /✗ 登录：连不上邮件服务器（\w+）。现在是 Claude 的云端会话，.*请在自己电脑上的 Claude 里用，或者改用云端连接器。\n/]] as const) {
      const { client } = await startLocal({ ...settings, ...extra });
      assert.match(textOf(await client.callTool({ name: 'check_connection', arguments: {} })), expected);
      await client.close();
    }
  });

  it('没填设置也能启动，用的时候说明去哪里填', async () => {
    const { client } = await startLocal({ QQMAIL_ADDRESS: '${user_config.address}', QQMAIL_AUTH_CODE: '' });
    assert.ok((await client.listTools()).tools.length > 0);
    assert.match(textOf(await client.callTool({ name: 'list_folders', arguments: {} })), /还没有填 QQ 邮箱地址和授权码。请在 Claude 的扩展或插件设置里/);
    await client.close();
  });
});

describe('桌面扩展', () => {
  /** 按官方工具的流程解包、代入设置，得到桌面版实际用的启动命令。用户名带中文和空格的电脑很常见。 */
  async function install(settings: Record<string, string | boolean>): Promise<{ args: string[]; env: Record<string, string> } | undefined> {
    const extensionPath = join(folder, '用户 张三#1 100%', 'Claude Extensions');
    assert.equal(await unpackExtension({ mcpbPath: at('desktop/qq-mail.mcpb'), outputDir: extensionPath, silent: true }), true);
    const manifest = JSON.parse(readFileSync(join(extensionPath, 'manifest.json'), 'utf8')) as Parameters<typeof getMcpConfigForManifest>[0]['manifest'];
    const config = await getMcpConfigForManifest({ manifest, extensionPath, systemDirs: {}, userConfig: settings, pathSeparator: sep });
    return config && { args: config.args ?? [], env: { ...mail, ...config.env } };
  }

  async function check(transport: Transport): Promise<void> {
    const client = new Client({ name: 'claude-ai', version: '0.1.0' });
    await client.connect(transport);
    assert.equal((await client.listTools()).tools.length, 14);
    assert.match(textOf(await client.callTool({ name: 'check_connection', arguments: {} })), /^QQ 邮箱已经连上，可以正常使用。\n/);
    const id = /id: (\S+)/.exec(textOf(await client.callTool({ name: 'search_messages', arguments: { query: '明天开会' } })))?.[1];
    assert.match(textOf(await client.callTool({ name: 'get_attachment', arguments: { message_id: id, attachment: '发票.pdf' } })), /电子发票 +¥350\.00/);
    await client.close();
  }

  it('装好填好就能用；必填的没填完时不启动', async () => {
    assert.equal(await install({ address: TEST_USER }), undefined);
    // 从网页上复制的内容常带空格
    const config = await install({ address: ` ${TEST_USER} `, auth_code: TEST_CODE.replace(/(.{4})/g, '$1 '), allow_send: true });
    await check(new StdioClientTransport({ command: NODE, args: config!.args, env: config!.env }));
  });

  it('由桌面版自带的环境加载时也能用', async () => {
    const config = await install({ address: TEST_USER, auth_code: TEST_CODE, allow_send: true });
    const child = fork(at('test/support/host.mjs'), config!.args, { execPath: NODE, execArgv: [], env: config!.env, stdio: ['ignore', 'inherit', 'inherit', 'ipc'] });
    let pending = '';
    const transport: Transport = {
      start: async () => {
        child.once('exit', () => transport.onclose?.());
        child.on('message', (data) => {
          const lines = `${pending}${String(data)}`.split('\n');
          pending = lines.pop() ?? '';
          for (const line of lines) transport.onmessage?.(JSON.parse(line));
        });
      },
      send: async (message) => void child.send(`${JSON.stringify(message)}\n`),
      close: async () => void child.kill(),
    };
    try {
      await check(transport);
    } finally {
      child.kill('SIGKILL');
    }
  });
});

describe('云端版', () => {
  async function startCloud(settings: Record<string, string> = {}): Promise<{ base: string; child: ChildProcess; exited: Promise<unknown> }> {
    const port = await freePort();
    const child = spawn(NODE, [at('cloud/start.mjs')], { env: { ...mail, PORT: String(port), HOST: '127.0.0.1', QQMAIL_SECRET: 'k7Qw9ZpL2mXc4VbN8sRt5YhJ3gFd6AeU', QQMAIL_ALLOWED: `${TEST_USER}, ${TEST_USER_163}`, ...settings }, stdio: ['ignore', 'pipe', 'inherit'] });
    await new Promise((resolve) => child.stdout?.once('data', resolve));
    return { base: `http://localhost:${port}`, child, exited: new Promise((resolve) => child.once('exit', (code) => resolve(code))) };
  }

  it('重启时先把手头的事办完再退出', async () => {
    const { base, child, exited } = await startCloud();
    try {
      const { client } = await connect(base);
      env.proxy.options.delayMs = 60;
      const task = client.callTool({ name: 'search_messages', arguments: {} });
      await sleep(150);
      child.kill('SIGTERM');
      assert.match(textOf(await task), /明天开会/);
      assert.equal(await exited, 0);
    } finally {
      env.proxy.options.delayMs = 0;
      child.kill('SIGKILL');
    }
  });

  it('能独立启动，从授权到读附件都正常', async () => {
    const { base, child, exited } = await startCloud();
    try {
      assert.match(await (await fetch(base)).text(), new RegExp(`${base}/mcp`));
      assert.deepEqual(await (await fetch(`${base}/status`)).json(), { ready: true, imap: true, smtp: true });
      assert.equal((await fetch(`${base}/mcp`, { method: 'POST' })).status, 401);
      const { client } = await connect(base);
      const id = /id: (\S+)/.exec(textOf(await client.callTool({ name: 'search_messages', arguments: {} })))?.[1];
      assert.match(textOf(await client.callTool({ name: 'get_attachment', arguments: { message_id: id, attachment: '发票.pdf' } })), /【第 1 页】\n电子发票 +¥350\.00/);
      await client.close();
      child.kill('SIGTERM');
      assert.equal(await exited, 0);
    } finally {
      child.kill('SIGKILL');
    }
  });

  it('同一个网站也能连 163 邮箱', async () => {
    const netease = await startEnv(NETEASE_SERVER);
    await netease.deliver('INBOX', sample({ from: '老周 <zhou@163.com>', to: TEST_USER_163, subject: '装修方案', text: '图纸在附件里' }));
    const { imapPort, smtpPort } = netease.endpoints;
    const certificates = join(folder, 'both.pem');
    writeFileSync(certificates, `${readFileSync(env.certs.caFile, 'utf8')}\n${readFileSync(netease.certs.caFile, 'utf8')}`);
    const { base, child } = await startCloud({ NODE_EXTRA_CA_CERTS: certificates, MAIL163_IMAP_HOST: 'localhost', MAIL163_IMAP_PORT: String(imapPort), MAIL163_SMTP_HOST: 'localhost', MAIL163_SMTP_PORT: String(smtpPort) });
    try {
      assert.deepEqual(await (await fetch(`${base}/163/status`)).json(), { ready: true, imap: true, smtp: true });
      const { client } = await connect(`${base}/163`, { send: '1' });
      assert.match(textOf(await client.callTool({ name: 'search_messages', arguments: {} })), /1\. 装修方案/);
      assert.match(textOf(await client.callTool({ name: 'check_connection', arguments: {} })), /^163 邮箱已经连上，可以正常使用。/);
      await client.close();
      const { client: another } = await connect(`${base}/163/2`);
      assert.deepEqual([another.getServerVersion()?.name, another.getServerVersion()?.title], ['163-mail-2', '163 邮箱 2']);
      await another.close();
      const { client: qq } = await connect(base);
      assert.match(textOf(await qq.callTool({ name: 'search_messages', arguments: {} })), /1\. 明天开会/);
      await qq.close();
    } finally {
      child.kill('SIGKILL');
      await netease.stop();
    }
  });

  it('在 Vercel 上另外放的几份都在，设置一样，没有超过免费版的 12 份', async () => {
    const files = readdirSync(at('cloud/api')).map((file) => `/api/${file}`).sort();
    assert.deepEqual(files, ['/api/index.mjs', ...HELPERS.map((path) => `${path}.mjs`)].sort());
    assert.ok(files.length <= 12, `${files.length} 份`);
    const { functions, rewrites } = JSON.parse(readFileSync(at('cloud/vercel.json'), 'utf8')) as { functions: Record<string, unknown>; rewrites: unknown };
    assert.deepEqual(functions, { 'api/*.mjs': { maxDuration: 60, includeFiles: 'server/**' } });
    assert.deepEqual(rewrites, [{ source: '/(.*)', destination: '/api' }]);
    const main = (await import(at('cloud/api/index.mjs'))) as { default: unknown };
    for (const path of HELPERS) assert.equal(((await import(at(`cloud${path}.mjs`))) as { default: unknown }).default, main.default, path);
  });

  it('按 Vercel 要求的形式导出', async () => {
    const { default: entry } = (await import(at('cloud/api/index.mjs'))) as { default: { fetch: (request: Request) => Promise<Response> } };
    const response = await entry.fetch(new Request('https://x.vercel.app/', { headers: { host: 'x.vercel.app', 'x-forwarded-host': 'x.vercel.app', 'x-forwarded-proto': 'https' } }));
    assert.equal(response.status, 503);
    assert.match(await response.text(), /还差一步/);
  });
});

describe('清单', () => {
  it('版本号、文件名和工具清单一致，不带个人信息', () => {
    const plugin = JSON.parse(readFileSync(at('plugin/.claude-plugin/plugin.json'), 'utf8')) as { version: string; name: string };
    const archive = readFileSync(at('desktop/qq-mail.mcpb'));
    const zip = new ZipReader(archive);
    const manifest = JSON.parse(zip.text('manifest.json') ?? '') as { version: string; name: string; tools: { name: string }[]; server: { entry_point: string } };
    assert.deepEqual([plugin.version, manifest.version], [VERSION, VERSION]);
    assert.ok(zip.names().includes(manifest.server.entry_point));
    assert.equal(manifest.tools.length, 14);
    for (const file of ['server/index.mjs', 'server/pdf.mjs']) {
      assert.equal(zip.text(file), readFileSync(at(`plugin/${file}`), 'utf8'));
      assert.ok(archive.includes(readFileSync(at(`plugin/${file}`))), `${file} 应当不压缩，原样放进安装包`);
    }
    assert.deepEqual(readFileSync(at('cloud/server/pdf.mjs')), readFileSync(at('plugin/server/pdf.mjs')));
  });
});

describe('链接', () => {
  it('说明和清单里的 GitHub 链接都指向放代码的分支', () => {
    for (const file of ['README.md', 'plugin/README.md', 'plugin/.claude-plugin/plugin.json']) {
      const text = readFileSync(at(file), 'utf8').replaceAll('%2F', '/');
      const branches = [...text.matchAll(/Agent-research(?:@|\/(?:blob|tree|raw)\/)([\w.-]+)/g)].map((match) => match[1]);
      assert.deepEqual([...new Set(branches)], [BRANCH], file);
      assert.doesNotMatch(text, /marketplace add \S+Agent-research\n/, `${file}：不写分支会从 master 安装`);
    }
  });
});

function alive(pid: number | null): boolean {
  try {
    return pid !== null && process.kill(pid, 0);
  } catch {
    return false;
  }
}
