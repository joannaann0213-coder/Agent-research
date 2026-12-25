import { createHash, randomUUID, timingSafeEqual } from 'node:crypto';
import type { MailAccount } from '../mail/client.ts';
import type { Permissions } from '../mcp/server.ts';
import type { Sealer } from './seal.ts';

/**
 * 给 Claude 用的 OAuth 2.1 授权服务：动态注册 + 授权码 + PKCE，凭据不落库。
 *
 * 跳转地址写死只允许 Claude 自己的回调和本机程序（Claude Code），
 * 所以别的网站没法借这个授权页骗走凭据。
 */

export const ACCESS_TOKEN_SECONDS = 3600;
const REFRESH_TOKEN_SECONDS = 180 * 86_400;
const REQUEST_SECONDS = 30 * 60;
const CODE_SECONDS = 120;

const CLAUDE_CALLBACKS = new Set(['https://claude.ai/api/mcp/auth_callback', 'https://claude.com/api/mcp/auth_callback']);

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

/** Claude 的回调地址，或本机程序的回调（端口每次不同，忽略端口）。 */
export function isAllowedRedirect(uri: string): boolean {
  if (CLAUDE_CALLBACKS.has(uri)) return true;
  return loopbackKey(uri) !== null;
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

export const isLoopback = (uri: string): boolean => loopbackKey(uri) !== null;

const sameRedirect = (registered: string, requested: string): boolean => registered === requested || (loopbackKey(registered) !== null && loopbackKey(registered) === loopbackKey(requested));

interface ClientBlob {
  r: string[];
}

export function registerClient(sealer: Sealer, body: unknown): Record<string, unknown> {
  const metadata = (typeof body === 'object' && body !== null ? body : {}) as Record<string, unknown>;
  const uris = Array.isArray(metadata.redirect_uris) ? metadata.redirect_uris : [];
  if (uris.length === 0 || uris.length > 10 || !uris.every((uri) => typeof uri === 'string' && uri.length <= 300)) {
    throw new OAuthError('invalid_redirect_uri', 'redirect_uris is required');
  }
  const allowed = (uris as string[]).filter(isAllowedRedirect);
  if (allowed.length !== uris.length) throw new OAuthError('invalid_redirect_uri', 'Only Claude callback URLs and loopback addresses are allowed');
  return {
    client_id: sealer.seal('client', { r: allowed } satisfies ClientBlob, null),
    client_id_issued_at: Math.floor(Date.now() / 1000),
    redirect_uris: allowed,
    token_endpoint_auth_method: 'none',
    grant_types: ['authorization_code', 'refresh_token'],
    response_types: ['code'],
    ...(typeof metadata.client_name === 'string' ? { client_name: metadata.client_name.slice(0, 100) } : {}),
  };
}

/** 检查 /authorize 的参数。client_id 和跳转地址不对时抛 OAuthError（不能跳转）；其他问题放在 failure 里，跳回去告诉 Claude。 */
export function parseAuthorization(sealer: Sealer, params: URLSearchParams, origin: string): { request: AuthorizationRequest; failure: OAuthError | null } {
  const clientId = params.get('client_id') ?? '';
  const client = sealer.open<ClientBlob>('client', clientId);
  if (!client) throw new OAuthError('invalid_client', '连接信息不对或已经失效。请回到 Claude 里删掉这个连接器，再重新添加。');
  const redirectUri = params.get('redirect_uri') ?? (client.r.length === 1 ? client.r[0]! : '');
  if (!isAllowedRedirect(redirectUri) || !client.r.some((uri) => sameRedirect(uri, redirectUri))) {
    throw new OAuthError('invalid_request', '跳转地址不对，已经拦下。请回到 Claude 里重新点「连接」。');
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

/** 用户点了同意：带着一次性的授权码跳回 Claude。 */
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

export function exchangeToken(sealer: Sealer, params: URLSearchParams, allowed: (address: string) => boolean): Record<string, unknown> {
  const grantType = params.get('grant_type');
  const clientId = params.get('client_id') ?? '';
  if (!sealer.open('client', clientId)) throw new OAuthError('invalid_client', 'Unknown client', 401);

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

/** 检查 Claude 每次请求带来的访问凭据。 */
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
    authorization_response_iss_parameter_supported: true,
  };
}

export function protectedResourceMetadata(origin: string, path: '' | '/mcp', name: string): Record<string, unknown> {
  return { resource: `${origin}${path}`, resource_name: name, authorization_servers: [origin], bearer_methods_supported: ['header'] };
}
