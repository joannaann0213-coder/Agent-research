import { WebStandardStreamableHTTPServerTransport } from '@modelcontextprotocol/sdk/server/webStandardStreamableHttp.js';
import { parseAddress, parseAuthCode, parseDisplayName } from '../auth/account.ts';
import {
  approve,
  authorizationServerMetadata,
  exchangeToken,
  type Grant,
  OAuthError,
  openRequest,
  parseAuthorization,
  protectedResourceMetadata,
  readAccessToken,
  redirectWith,
  registerClient,
  sealRequest,
} from '../auth/oauth.ts';
import { type ConsentError, type ConsentForm, consentPage, EMPTY_FORM, messagePage } from '../auth/pages.ts';
import { RateLimit } from '../auth/ratelimit.ts';
import { Sealer } from '../auth/seal.ts';
import { endpointsFromEnv } from '../constants.ts';
import { MailError } from '../errors.ts';
import { type MailAccount, MailPool, toMailError } from '../mail/client.ts';
import { verifySmtp } from '../mail/smtp.ts';
import { DEFAULT_TIME_ZONE, isTimeZone } from '../mail/time.ts';
import { createMailServer } from '../mcp/server.ts';
import { cloudPluginFiles } from '../plugin/content.ts';
import { type Connector, connectorOf, type Provider, PROVIDERS, QQ } from '../providers.ts';
import { readConfig } from './config.ts';
import { ICONS } from './icon.ts';
import { landingPage } from './landing.ts';
import { renderPage } from './layout.ts';
import { QUICK, Reachability } from './reachability.ts';
import { HELPERS, Relay } from './relay.ts';
import { createZip } from './zip-writer.ts';

export interface AppOptions {
  env?: NodeJS.ProcessEnv;
  /** 测试时换成连接测试服务器的连接池。没写到的邮箱用默认的。 */
  pools?: MailPool[];
  /** 这个网站放在别的机器上的另外几份。默认只有在 Vercel 上才有。 */
  helpers?: string[];
  /** 帮忙的机器自己也连不上时，怎么结束自己。测试时换掉。 */
  retire?: () => void;
}

export interface App {
  /** clientIp 只用来限流。 */
  handle(request: Request, clientIp?: string): Promise<Response>;
  close(): Promise<void>;
}

/** 一种邮箱的连接器。它们共用一个网站，但网址、凭据和工具都是分开的，在 Claude 或 ChatGPT 里各加一个。 */
interface Mailbox {
  provider: Provider;
  pool: MailPool;
  reachability: Reachability;
  /** 连不上收信服务器时，可以交给别的机器。用不着的是 null。 */
  relay: Relay | null;
}

/** 一次请求，和处理它要用到的几样东西。 */
interface Visit {
  request: Request;
  mailbox: Mailbox;
  connector: Connector;
  origin: string;
  /** 这个连接器对外的网址。签发的凭据只能在它下面用。 */
  base: string;
  clientIp: string;
  /** 是替别的机器办的，不能再转交，免得转来转去。 */
  helping: boolean;
}

const FORM_LIMIT = 64_000;
const MCP_LIMIT = 4_000_000;

export function createApp(options: AppOptions = {}): App {
  const env = options.env ?? process.env;
  const config = readConfig(env);
  const sealer = new Sealer(config.secret);
  const helpers = options.helpers ?? (env.VERCEL ? HELPERS : []);
  // 没设好密钥时，谁都能仿造交接用的信封，所以不能用
  const helped = helpers.length > 0 && config.problems.length === 0 ? new Relay(sealer, helpers) : null;
  const mailboxes: Mailbox[] = PROVIDERS.map((provider) => {
    const pool = options.pools?.find((item) => item.provider.id === provider.id) ?? new MailPool({ provider, endpoints: endpointsFromEnv(provider.envPrefix, env) });
    const relay = provider.ignoresSomeMachines ? helped : null;
    return { provider, pool, relay, reachability: new Reachability(pool, relay ? QUICK : undefined) };
  });
  let retired = false;
  /** 同时有几个请求问到时，也只结束一次。 */
  const retire = (): void => {
    if (!retired) (options.retire ?? endThisMachine)();
    retired = true;
  };
  const allowed = (address: string): boolean => config.allowed === null || config.allowed.has(address);

  // 反复试授权码会让邮箱限制登录，也可能是有人在猜，所以要限次数
  const perIp = new RateLimit(20, 10 * 60_000);
  const perAddress = new RateLimit(8, 15 * 60_000);
  /** 只有不设名单时才需要：有名单时，能试的邮箱本来就只有那几个。 */
  const overall = new RateLimit(200, 10 * 60_000);
  /** 名单外的邮箱单独计数，免得陌生人乱试，把真正的主人也挡在外面。 */
  const strangers = new RateLimit(20, 10 * 60_000);

  /** 对外的网址。平台会在转发时带上真实的域名和协议。 */
  function originOf(request: Request): string {
    if (config.publicUrl) return config.publicUrl;
    const url = new URL(request.url);
    const host = request.headers.get('x-forwarded-host')?.split(',')[0]?.trim() || request.headers.get('host') || url.host;
    const protocol = request.headers.get('x-forwarded-proto')?.split(',')[0]?.trim() || url.protocol.replace(':', '');
    return /^[\w.-]+(?::\d+)?$/.test(host) ? `${protocol === 'http' ? 'http' : 'https'}://${host.toLowerCase()}` : url.origin;
  }

  /**
   * 网址归哪个连接器管：/163 下面的归 163 邮箱，其余归 QQ 邮箱；再往下一层的 /2 到 /9 是同一家的第几个邮箱。
   * path 是去掉这一段以后的部分。/.well-known/ 里那几份说明，标准写法是把这一段放在最后，也有程序放在最前面，两种都认。
   */
  function locate(request: Request): { mailbox: Mailbox; connector: Connector; path: string } {
    const path = new URL(request.url).pathname.replace(/(.)\/$/, '$1');
    const [, wellKnown = '', rest = ''] = /^(\/\.well-known\/[^/]+)?(.*)$/.exec(path) ?? [];
    const mailbox = mailboxes.find(({ provider: { base } }) => base && (rest === base || rest.startsWith(`${base}/`))) ?? mailboxes[0]!;
    const number = /^\/([2-9])(?:\/|$)/.exec(rest.slice(mailbox.provider.base.length))?.[1];
    const connector = connectorOf(mailbox.provider, Number(number ?? 1));
    return { mailbox, connector, path: `${wellKnown}${rest.slice(connector.path.length)}` || '/' };
  }

  /** 替另一台机器办事。信封只有这个网站自己封得出来；别人直接访问这些网址，和不存在一样。 */
  async function help(relay: Relay, request: Request): Promise<Response> {
    const parcel = relay.open(request);
    const mailbox = parcel && mailboxes.find(({ provider }) => provider.base === parcel.base);
    if (!parcel || !mailbox) return json({ error: 'not_found' }, 404);
    if (!(await mailbox.reachability.imap({ no: 20_000 }))) {
      retire();
      return relay.refuse();
    }
    if (!parcel.work) return relay.done(new Response(null, { status: 204 }));
    const { url, headers, ip } = parcel.work;
    return relay.done(await handle(new Request(url, { method: 'POST', headers, body: await readBody(request, MCP_LIMIT) }), ip, true));
  }

  /** 别的机器里，有没有连得上收信服务器的。 */
  async function othersCan({ provider, relay, reachability }: Mailbox, origin: string): Promise<boolean> {
    if (await relay?.anyone(origin, provider.base)) return true;
    reachability.forget();
    return false;
  }

  /**
   * 这台机器连不上收信服务器时，把请求交给连得上的那台，返回它的答复。
   * 返回 null 就在这台办：这台连得上，或者哪台都连不上（照常办，让用户看到原因；下次重新检查，一恢复就能用）。
   */
  async function handOver({ request, mailbox: { provider, relay, reachability }, origin, clientIp, helping }: Visit, body: string): Promise<Response | null> {
    if (!relay || helping || (await reachability.imap())) return null;
    const answer = await relay.handOver(origin, provider.base, request, body, clientIp);
    if (!answer) reachability.forget();
    return answer;
  }

  async function handle(request: Request, clientIp: string, helping = false): Promise<Response> {
    if (helped?.isHelper(new URL(request.url).pathname)) return await help(helped, request);
    const { mailbox, connector, path } = locate(request);
    const { provider, pool } = mailbox;
    const origin = originOf(request);
    const base = `${origin}${connector.path}`;
    const visit: Visit = { request, mailbox, connector, origin, base, clientIp, helping };
    const { method } = request;
    const isGet = method === 'GET' || method === 'HEAD';

    if (isGet) {
      switch (path) {
        case '/':
          return renderPage(landingPage({ connector, base: `${config.shareUrl ?? origin}${connector.path}`, problems: config.problems, restricted: config.allowed !== null, endpoints: pool.endpoints() }), provider);
        case '/icon.png':
        case '/favicon.ico':
          return new Response(new Uint8Array(ICONS[provider.theme]), { headers: { 'content-type': 'image/png', 'cache-control': 'public, max-age=86400', 'x-content-type-options': 'nosniff' } });
        case '/robots.txt':
          return new Response('User-agent: *\nDisallow: /\n', { headers: { 'content-type': 'text/plain; charset=utf-8' } });
        case '/status':
          return json({ ready: config.problems.length === 0, ...(await mailbox.reachability.status(() => othersCan(mailbox, origin))) });
      }
    }
    if (config.problems.length > 0) {
      const accepts = request.headers.get('accept') ?? '';
      if (isGet && accepts.includes('text/html')) return renderPage(landingPage({ connector, base, problems: config.problems, restricted: true, endpoints: pool.endpoints() }), provider);
      return json({ error: 'server_error', error_description: `Not configured yet. Open ${origin}/ for instructions.` }, 503);
    }
    if (isGet) {
      switch (path) {
        case '/plugin.zip': {
          if (connector.path !== QQ.base) break;
          const files = { ...cloudPluginFiles(config.shareUrl ?? origin), '.claude-plugin/icon.png': ICONS[provider.theme] };
          return new Response(new Uint8Array(createZip(files)), {
            headers: { 'content-type': 'application/zip', 'content-disposition': 'attachment; filename="qq-mail-plugin.zip"', 'cache-control': 'no-store', 'x-content-type-options': 'nosniff' },
          });
        }
        case '/.well-known/oauth-protected-resource':
          return json(protectedResourceMetadata(base, '', connector.name));
        case '/.well-known/oauth-protected-resource/mcp':
          return json(protectedResourceMetadata(base, '/mcp', connector.name));
        case '/.well-known/oauth-authorization-server':
        case '/.well-known/oauth-authorization-server/mcp':
        case '/.well-known/openid-configuration':
        case '/.well-known/openid-configuration/mcp':
          return json(authorizationServerMetadata(base));
        case '/authorize':
          return showConsent(visit);
      }
    }
    if (path === '/mcp' || (path === '/' && !isGet)) return await handleMcp(visit, path === '/' ? '' : '/mcp');
    if (method === 'POST') {
      if (path === '/authorize') return await submitConsent(visit);
      if (path === '/token') return await oauthJson(provider, async () => exchangeToken(sealer, await readForm(request), allowed, request.headers.get('authorization')));
      if (path === '/register') return await oauthJson(provider, async () => registerClient(sealer, JSON.parse(await readBody(request, FORM_LIMIT))), 201);
    }
    if (['/authorize', '/token', '/register'].includes(path)) return json({ error: 'invalid_request', error_description: 'Method not allowed' }, 405);
    return json({ error: 'not_found' }, 404);
  }

  function showConsent({ request, connector, origin, base }: Visit): Response {
    const { provider } = connector;
    try {
      const { request: authorization, failure } = parseAuthorization(sealer, new URL(request.url).searchParams, base);
      if (failure) {
        noteRefusal(failure);
        return redirect(redirectWith(authorization.redirectUri, { error: failure.error, error_description: failure.message, state: authorization.state, iss: base }));
      }
      return renderPage(consentPage({ connector, sealedRequest: sealRequest(sealer, authorization), redirectUri: authorization.redirectUri, host: new URL(origin).host, form: EMPTY_FORM }), provider);
    } catch (error) {
      if (!(error instanceof OAuthError)) throw error;
      noteRefusal(error);
      return renderPage(messagePage('没法继续连接', [error.message], 400), provider);
    }
  }

  async function submitConsent(visit: Visit): Promise<Response> {
    const { request, mailbox: { provider, pool }, connector, origin, base, clientIp } = visit;
    // 只接受从自己页面提交的表单
    const source = request.headers.get('origin');
    if (source !== null && source !== 'null' && source !== origin) return renderPage(messagePage('没法继续连接', ['这次提交不是从授权页发出的，已经拦下。请回到 Claude 或 ChatGPT 里重新点「连接」。'], 403), provider);

    const body = await readBody(request, FORM_LIMIT);
    const form = new URLSearchParams(body);
    const sealed = form.get('request');
    const authorization = openRequest(sealer, sealed);
    // 从哪个邮箱的授权页打开，就只能在那一页提交
    if (!authorization || authorization.a !== base) return renderPage(messagePage('页面过期了', ['这个页面打开太久，已经失效。请回到 Claude 或 ChatGPT 里重新点「连接」。'], 400), provider);
    if (form.get('action') === 'cancel') return redirect(redirectWith(authorization.u, { error: 'access_denied', state: authorization.s, iss: base }));

    const filled: ConsentForm = {
      address: (form.get('address') ?? '').trim().slice(0, 100),
      displayName: parseDisplayName(form.get('display_name') ?? ''),
      organize: form.get('organize') === '1',
      send: form.get('send') === '1',
    };
    const again = (message: string, field: ConsentError['field'], more: Pick<ConsentError, 'tips' | 'serverText'> = {}): Response =>
      renderPage(consentPage({ connector, sealedRequest: String(sealed), redirectUri: authorization.u, host: new URL(origin).host, form: filled, error: { message, field, ...more } }), provider);

    let address: string;
    try {
      address = parseAddress(filled.address, provider);
    } catch (error) {
      return again((error as Error).message, 'address');
    }
    filled.address = address;
    let authCode: string;
    try {
      authCode = parseAuthCode(form.get('auth_code') ?? '', provider);
    } catch (error) {
      return again((error as Error).message, 'auth_code');
    }
    const tooMany = `试的次数太多了，请过十几分钟再试。连续登录失败，${provider.name}可能会暂时不让登录。`;
    if (!allowed(address)) {
      if (!strangers.take(clientIp)) return again(tooMany, null);
      return again('这个邮箱不在允许名单里。请搭建这个服务的人把它加进 QQMAIL_ALLOWED，再重新部署。', 'address');
    }
    if (!perIp.take(clientIp) || !perAddress.take(address) || (config.allowed === null && !overall.take('all'))) return again(tooMany, null);

    const zone = form.get('time_zone') ?? '';
    const account: MailAccount = { address, authCode, displayName: filled.displayName, timeZone: config.timeZone ?? (isTimeZone(zone) ? zone : DEFAULT_TIME_ZONE) };
    try {
      const answer = await handOver(visit, body);
      if (answer) {
        if (answer.status === 303) perAddress.reset(address);
        return answer;
      }
      await pool.verify(account);
      if (filled.send) await verifySmtp(pool, account);
    } catch (error) {
      const failure = toMailError(error, pool);
      if (failure.code !== 'auth_failed') return again(failure.message, null);
      return again(`${provider.name}没有接受这个邮箱和授权码。请检查：`, 'auth_code', { tips: provider.loginTips(authCode), serverText: failure.serverText });
    }
    perAddress.reset(address);
    const grant: Grant = { account, permissions: { organize: filled.organize, send: filled.send } };
    return redirect(approve(sealer, authorization, grant));
  }

  async function handleMcp(visit: Visit, path: '' | '/mcp'): Promise<Response> {
    const { request, mailbox: { provider, pool }, connector, origin, base } = visit;
    const header = request.headers.get('authorization');
    const grant = readAccessToken(sealer, header, base);
    if (!grant || !allowed(grant.account.address)) {
      const metadata = `resource_metadata="${origin}/.well-known/oauth-protected-resource${connector.path}${path}"`;
      return json({ error: 'invalid_token', error_description: `Connect ${provider.englishName} to continue` }, 401, {
        'www-authenticate': `Bearer ${header ? 'error="invalid_token", ' : ''}${metadata}`,
      });
    }
    if (request.method !== 'POST') return json({ jsonrpc: '2.0', id: null, error: { code: -32000, message: 'Method not allowed' } }, 405, { allow: 'POST' });

    let body: string;
    let parsedBody: { id?: unknown; method?: unknown } | null;
    try {
      body = await readBody(request, MCP_LIMIT);
      parsedBody = JSON.parse(body);
    } catch (error) {
      if (error instanceof MailError) return json({ jsonrpc: '2.0', id: null, error: { code: -32600, message: 'Request too large' } }, 413);
      return json({ jsonrpc: '2.0', id: null, error: { code: -32700, message: 'Parse error' } }, 400);
    }
    // 只有用工具时才要连邮箱，别的（比如问有哪些工具）在哪台都能答
    if (parsedBody?.method === 'tools/call') {
      try {
        const answer = await handOver(visit, body);
        if (answer) return answer;
      } catch (error) {
        if (!(error instanceof MailError)) throw error;
        const text = '和邮件服务器的连接中断了，不知道有没有办成。如果是在发信或改动邮件，请先看看结果，再决定要不要重试。';
        return json({ jsonrpc: '2.0', id: parsedBody.id, result: { content: [{ type: 'text', text }], isError: true } });
      }
    }
    const server = createMailServer({ pool, account: () => grant.account, permissions: grant.permissions, icon: `${base}/icon.png`, connector });
    const transport = new WebStandardStreamableHTTPServerTransport({ enableJsonResponse: true });
    // SDK 的类型没有考虑 exactOptionalPropertyTypes
    await server.connect(transport as Parameters<typeof server.connect>[0]);
    try {
      return await transport.handleRequest(request, { parsedBody });
    } finally {
      void server.close().catch(() => {});
    }
  }

  return {
    handle: async (request, clientIp = 'unknown') => {
      try {
        return await handle(request, clientIp);
      } catch (error) {
        if (error instanceof MailError && error.code === 'too_large') return json({ error: 'invalid_request', error_description: 'Request too large' }, 413);
        // 只记错误类型和位置，不记请求内容
        console.error('request failed:', error instanceof Error ? `${error.name} ${error.stack?.split('\n')[1]?.trim() ?? ''}` : typeof error);
        return json({ error: 'server_error' }, 500);
      }
    },
    close: async () => void (await Promise.all(mailboxes.map(({ pool }) => pool.close()))),
  };
}

/**
 * 帮忙的机器连不上收信服务器，留着也没有用。结束自己，平台下次会启动新的一台，网络出口也可能不同。
 * Vercel 遇到没人接住的错误时，会先让手头的请求办完，再结束程序，所以不会打断正在办的事。
 */
function endThisMachine(): void {
  setImmediate(() => {
    throw new Error('This machine cannot reach the mail server. Ending it so that a new one takes over. (Expected, nothing to fix.)');
  });
}

function json(value: unknown, status = 200, headers: Record<string, string> = {}): Response {
  return new Response(JSON.stringify(value), { status, headers: { 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store', 'x-content-type-options': 'nosniff', ...headers } });
}

function redirect(location: string): Response {
  return new Response(null, { status: 303, headers: { location, 'cache-control': 'no-store', 'referrer-policy': 'no-referrer' } });
}

/** 连接被拒时记下原因，方便查卡在哪一步。原因是固定的几句话，最多带上对方的回调地址，没有个人信息。 */
function noteRefusal({ error, message }: OAuthError): void {
  console.warn(`connect refused: ${error} (${message})`);
}

async function oauthJson({ englishName }: Provider, action: () => Promise<Record<string, unknown>>, status = 200): Promise<Response> {
  try {
    return json(await action(), status, { pragma: 'no-cache' });
  } catch (error) {
    if (error instanceof OAuthError) {
      noteRefusal(error);
      return json({ error: error.error, error_description: error.message }, error.status, error.status === 401 ? { 'www-authenticate': `Basic realm="${englishName}"` } : {});
    }
    if (error instanceof SyntaxError) return json({ error: 'invalid_request', error_description: 'Malformed request body' }, 400);
    throw error;
  }
}

async function readForm(request: Request): Promise<URLSearchParams> {
  return new URLSearchParams(await readBody(request, FORM_LIMIT));
}

async function readBody(request: Request, limit: number): Promise<string> {
  if (Number(request.headers.get('content-length') ?? 0) > limit) throw new MailError('too_large', 'Request too large');
  const chunks: Uint8Array[] = [];
  let size = 0;
  if (request.body) {
    for await (const chunk of request.body as unknown as AsyncIterable<Uint8Array>) {
      size += chunk.length;
      if (size > limit) throw new MailError('too_large', 'Request too large');
      chunks.push(chunk);
    }
  }
  return Buffer.concat(chunks).toString('utf8');
}
