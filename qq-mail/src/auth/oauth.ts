import { createHash, randomUUID, timingSafeEqual } from 'node:crypto';
import type { MailAccount } from '../mail/client.ts';
import type { Permissions } from '../mcp/server.ts';
import type { Sealer } from './seal.ts';

/**
 * 给 Claude 和 ChatGPT 用的 OAuth 2.1 授权服务：动态注册 + 授权码 + PKCE，凭据不落库。
 *
 * 跳转地址写死只允许这两家自己的回调和本机程序（Claude Code、Codex 等），
 * 所以别的网站没法借这个授权页骗走凭据。
 */

export const ACCESS_TOKEN_SECONDS = 3600;
const REFRESH_TOKEN_SECONDS = 180 * 86_400;
const REQUEST_SECONDS = 30 * 60;
const CODE_SECONDS = 120;

const CLAUDE_CALLBACKS = new Set(['https://claude.ai/api/mcp/auth_callback', 'https://claude.com/api/mcp/auth_callback']);
/** ChatGPT 有两种回调：固定的一个，和每个连接各自带编号的。 */
const CHATGPT_CALLBACK = /^https:\/\/chatgpt\.com\/(?:connector_platform_oauth_redirect|connector\/oauth\/[\w-]{1,200})$/;

export interface Grant {
  account: MailAccount;
  permissions: Permissions;
}

export interface AuthorizationRequest {
  clientId: string;
  redirectUri: string;
  state: string;
  codeChallenge: string;
  /** 这个服务的网址。凭据只能在签发它的网址上用。 */
  origin: string;
}

export class OAuthError extends Error {
  readonly error: string;
  readonly status: number;

  constructor(error: string, description: string, status = 400) {
    super(description);
    this.error = error;
    this.status = status;
  }
}

/** 来连接的是谁。本机程序的回调认不出是哪一个（端口每次不同，忽略端口）。 */
export type Asker = 'Claude' | 'ChatGPT' | 'local';

export function askerOf(uri: string): Asker | null {
  if (CLAUDE_CALLBACKS.has(uri)) return 'Claude';
  if (CHATGPT_CALLBACK.test(uri)) return 'ChatGPT';
  return loopbackKey(uri) === null ? null : 'local';
}

export const isAllowedRedirect = (uri: string): boolean => askerOf(uri) !== null;

/** 报错和日志里用的短写法：参数只标出有没有，不写内容。 */
function shortUri(uri: string): string {
  try {
    const url = new URL(uri);
    return `${url.protocol}//${url.username || url.password ? '…@' : ''}${url.host}${url.pathname.slice(0, 100)}${url.search ? '?…' : ''}${url.hash ? '#…' : ''}`;
  } catch {
    return '(unreadable)';
  }
}

function loopbackKey(uri: string): string | null {
  let url: URL;
  try {
    url = new URL(uri);
  } catch {
    return null;
  }
  if (url.protocol !== 'http:' || !['localhost', '127.0.0.1', '[::1]'].includes(url.hostname)) return null;
  if (url.username || url.password || url.search || url.hash) return null;
  return `${url.hostname}${url.pathname}`;
}

const sameRedirect = (registered: string, requested: string): boolean => registered === requested || (loopbackKey(registered) !== null && loopbackKey(registered) === loopbackKey(requested));

interface ClientBlob {
  r: string[];
  /** 登记时选了用密钥的方式，换凭据时要核对密钥。 */
  s?: 1;
}

const SECRET_METHODS = ['client_secret_post', 'client_secret_basic'];

export function registerClient(sealer: Sealer, body: unknown): Record<string, unknown> {
  const metadata = (typeof body === 'object' && body !== null ? body : {}) as Record<string, unknown>;
  const uris = Array.isArray(metadata.redirect_uris) ? metadata.redirect_uris : [];
  if (uris.length === 0 || uris.length > 10 || !uris.every((uri) => typeof uri === 'string' && uri.length <= 300)) {
    throw new OAuthError('invalid_redirect_uri', 'redirect_uris is required');
  }
  // 有的程序会一次登记好几个地址，只留下认识的那些（RFC 7591 允许这样改，结果里会写明留下了哪些）
  const allowed = (uris as string[]).filter(isAllowedRedirect);
  if (allowed.length === 0) throw new OAuthError('invalid_redirect_uri', `Only Claude and ChatGPT callback URLs and loopback addresses are allowed. Got: ${(uris as string[]).slice(0, 3).map(shortUri).join(', ')}`);
  // 对方要求用哪种方式，就答复哪种。答复得不一样，ChatGPT 可能当成出错
  const requested = metadata.token_endpoint_auth_method;
  const method = typeof requested === 'string' && SECRET_METHODS.includes(requested) ? requested : 'none';
  const client: ClientBlob = method === 'none' ? { r: allowed } : { r: allowed, s: 1 };
  const clientId = sealer.seal('client', { ...client }, null);
  // ChatGPT 选了「不用密钥」，有时还是要求答复里有一个。照给，但用不用都行：真正防盗用靠 PKCE
  const withSecret = method !== 'none' || allowed.some((uri) => askerOf(uri) === 'ChatGPT');
  return {
    client_id: clientId,
    client_id_issued_at: Math.floor(Date.now() / 1000),
    ...(withSecret ? { client_secret: sealer.seal('client-secret', { c: digest(clientId) }, null), client_secret_expires_at: 0 } : {}),
    redirect_uris: allowed,
    token_endpoint_auth_method: method,
    grant_types: ['authorization_code', 'refresh_token'],
    response_types: ['code'],
    ...(typeof metadata.client_name === 'string' ? { client_name: metadata.client_name.slice(0, 100) } : {}),
  };
}

/** 检查 /authorize 的参数。client_id 和跳转地址不对时抛 OAuthError（不能跳转）；其他问题放在 failure 里，跳回去告诉对方。 */
export function parseAuthorization(sealer: Sealer, params: URLSearchParams, origin: string): { request: AuthorizationRequest; failure: OAuthError | null } {
  const clientId = params.get('client_id') ?? '';
  const client = sealer.open<ClientBlob>('client', clientId);
  if (!client) throw new OAuthError('invalid_client', '连接信息不对或已经失效。请回到 Claude 或 ChatGPT 里删掉这个连接，再重新添加。');
  const redirectUri = params.get('redirect_uri') ?? (client.r.length === 1 ? client.r[0]! : '');
  if (!isAllowedRedirect(redirectUri) || !client.r.some((uri) => sameRedirect(uri, redirectUri))) {
    throw new OAuthError('invalid_request', '跳转地址不对，已经拦下。请回到 Claude 或 ChatGPT 里重新点「连接」。');
  }
  const request: AuthorizationRequest = {
    clientId,
    redirectUri,
    state: params.get('state') ?? '',
    codeChallenge: params.get('code_challenge') ?? '',
    origin,
  };
  let failure: OAuthError | null = null;
  if (params.get('response_type') !== 'code') failure = new OAuthError('unsupported_response_type', 'response_type must be code');
  else if (!/^[\w-]{43}$/.test(request.codeChallenge) || params.get('code_challenge_method') !== 'S256') failure = new OAuthError('invalid_request', 'PKCE with S256 is required');
  else if (!isOurResource(params.get('resource'), origin)) failure = new OAuthError('invalid_target', 'Unknown resource');
  return { request, failure };
}

/** 连接地址可以是 /mcp，也可以是网站首页（有人会漏掉后面的 /mcp）。 */
function isOurResource(value: string | null, origin: string): boolean {
  return !value || [origin, `${origin}/mcp`].includes(value.replace(/\/$/, ''));
}

interface RequestBlob {
  c: string;
  u: string;
  s: string;
  h: string;
  a: string;
}

/** 授权页表单里带着的隐藏信息，用户和网页脚本都改不了。 */
export function sealRequest(sealer: Sealer, request: AuthorizationRequest): string {
  return sealer.seal('request', { c: digest(request.clientId), u: request.redirectUri, s: request.state, h: request.codeChallenge, a: request.origin } satisfies RequestBlob, REQUEST_SECONDS);
}

export function openRequest(sealer: Sealer, sealed: unknown): RequestBlob | null {
  return sealer.open<RequestBlob>('request', sealed);
}

interface GrantBlob {
  /** 邮箱地址、授权码、名字、时区、权限。 */
  m: [string, string, string, string, number];
}

const packGrant = ({ account, permissions }: Grant): GrantBlob => ({
  m: [account.address, account.authCode, account.displayName, account.timeZone, (permissions.organize ? 1 : 0) + (permissions.send ? 2 : 0)],
});

function unpackGrant({ m: [address, authCode, displayName, timeZone, bits] }: GrantBlob): Grant {
  return { account: { address, authCode, displayName, timeZone }, permissions: { organize: (bits & 1) !== 0, send: (bits & 2) !== 0 } };
}

interface CodeBlob extends GrantBlob {
  c: string;
  u: string;
  h: string;
  a: string;
  j: string;
}

interface TokenBlob extends GrantBlob {
  c: string;
  a: string;
}

/** 用户点了同意：带着一次性的授权码跳回去。 */
export function approve(sealer: Sealer, request: RequestBlob, grant: Grant): string {
  const code = sealer.seal('code', { c: request.c, u: request.u, h: request.h, a: request.a, j: randomUUID(), ...packGrant(grant) } satisfies CodeBlob, CODE_SECONDS);
  return redirectWith(request.u, { code, state: request.s, iss: request.a });
}

export function redirectWith(uri: string, params: Record<string, string>): string {
  const url = new URL(uri);
  for (const [key, value] of Object.entries(params)) if (value) url.searchParams.set(key, value);
  return url.toString();
}

/** 用过的授权码。服务可能有多个实例，所以只是尽力而为；真正防盗用靠 PKCE 和两分钟有效期。 */
const usedCodes = new Map<string, number>();

/** 登记得到的编号和密钥，可以放在请求内容里，也可以放在 Basic 请求头里。 */
function clientCredentials(params: URLSearchParams, authorization: string | null): { clientId: string; clientSecret: string | null } {
  const basic = /^Basic\s+([\w+/=-]+)\s*$/i.exec(authorization ?? '')?.[1];
  if (!basic) return { clientId: params.get('client_id') ?? '', clientSecret: params.get('client_secret') };
  // 两样都只有字母、数字、- 和 _，不用再解一次网址编码
  const [clientId = '', clientSecret = null] = Buffer.from(basic, 'base64').toString('utf8').split(':');
  return { clientId, clientSecret };
}

export function exchangeToken(sealer: Sealer, params: URLSearchParams, allowed: (address: string) => boolean, authorization: string | null = null): Record<string, unknown> {
  const grantType = params.get('grant_type');
  const { clientId, clientSecret } = clientCredentials(params, authorization);
  const client = sealer.open<ClientBlob>('client', clientId);
  if (!client) throw new OAuthError('invalid_client', 'Unknown client', 401);
  if (client.s && sealer.open<{ c: string }>('client-secret', clientSecret)?.c !== digest(clientId)) throw new OAuthError('invalid_client', 'Wrong client secret', 401);

  if (grantType === 'authorization_code') {
    const code = sealer.open<CodeBlob>('code', params.get('code'));
    if (!code || code.c !== digest(clientId)) throw new OAuthError('invalid_grant', 'Authorization code is invalid or expired');
    const redirectUri = params.get('redirect_uri');
    if (redirectUri !== null && redirectUri !== code.u) throw new OAuthError('invalid_grant', 'redirect_uri does not match');
    if (!isOurResource(params.get('resource'), code.a)) throw new OAuthError('invalid_target', 'Unknown resource');
    if (!verifyPkce(params.get('code_verifier') ?? '', code.h)) throw new OAuthError('invalid_grant', 'PKCE verification failed');
    const now = Date.now() / 1000;
    for (const [id, expires] of usedCodes) if (expires < now) usedCodes.delete(id);
    if (usedCodes.has(code.j)) throw new OAuthError('invalid_grant', 'Authorization code was already used');
    usedCodes.set(code.j, code.exp);
    return issueTokens(sealer, code, allowed);
  }
  if (grantType === 'refresh_token') {
    const token = sealer.open<TokenBlob>('refresh', params.get('refresh_token'));
    if (!token || token.c !== digest(clientId)) throw new OAuthError('invalid_grant', 'Refresh token is invalid or expired');
    if (!isOurResource(params.get('resource'), token.a)) throw new OAuthError('invalid_target', 'Unknown resource');
    return issueTokens(sealer, token, allowed);
  }
  throw new OAuthError('unsupported_grant_type', 'Use authorization_code or refresh_token');
}

function issueTokens(sealer: Sealer, source: TokenBlob, allowed: (address: string) => boolean): Record<string, unknown> {
  if (!allowed(source.m[0])) throw new OAuthError('invalid_grant', 'This mailbox is no longer allowed');
  const blob: TokenBlob = { c: source.c, a: source.a, m: source.m };
  return {
    access_token: sealer.seal('access', { ...blob }, ACCESS_TOKEN_SECONDS),
    token_type: 'Bearer',
    expires_in: ACCESS_TOKEN_SECONDS,
    refresh_token: sealer.seal('refresh', { ...blob }, REFRESH_TOKEN_SECONDS),
  };
}

/** 检查每次请求带来的访问凭据。 */
export function readAccessToken(sealer: Sealer, header: string | null, origin: string): Grant | null {
  const token = /^Bearer\s+([\w-]+)\s*$/i.exec(header ?? '')?.[1];
  if (!token) return null;
  const blob = sealer.open<TokenBlob>('access', token);
  return blob && blob.a === origin ? unpackGrant(blob) : null;
}

function verifyPkce(verifier: string, challenge: string): boolean {
  if (!/^[\w.~-]{43,128}$/.test(verifier)) return false;
  const actual = Buffer.from(createHash('sha256').update(verifier).digest('base64url'));
  const expected = Buffer.from(challenge);
  return actual.length === expected.length && timingSafeEqual(actual, expected);
}

const digest = (value: string): string => createHash('sha256').update(value).digest('base64url').slice(0, 22);

export function authorizationServerMetadata(origin: string): Record<string, unknown> {
  return {
    issuer: origin,
    authorization_endpoint: `${origin}/authorize`,
    token_endpoint: `${origin}/token`,
    registration_endpoint: `${origin}/register`,
    response_types_supported: ['code'],
    response_modes_supported: ['query'],
    grant_types_supported: ['authorization_code', 'refresh_token'],
    token_endpoint_auth_methods_supported: ['none'],
    code_challenge_methods_supported: ['S256'],
    // 长期登录一直都给，这里写明是因为有的程序看到它才会自动续期，否则一小时就掉线
    scopes_supported: ['offline_access'],
    authorization_response_iss_parameter_supported: true,
  };
}

export function protectedResourceMetadata(origin: string, path: '' | '/mcp', name: string): Record<string, unknown> {
  return { resource: `${origin}${path}`, resource_name: name, authorization_servers: [origin], bearer_methods_supported: ['header'] };
}
