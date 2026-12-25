import assert from 'node:assert/strict';
import type { OAuthClientProvider } from '@modelcontextprotocol/sdk/client/auth.js';
import { UnauthorizedError } from '@modelcontextprotocol/sdk/client/auth.js';
import { Client } from '@modelcontextprotocol/sdk/client/index.js';
import { StreamableHTTPClientTransport } from '@modelcontextprotocol/sdk/client/streamableHttp.js';
import type { OAuthClientInformationMixed, OAuthClientMetadata, OAuthTokens } from '@modelcontextprotocol/sdk/shared/auth.js';
import { TEST_CODE, TEST_USER, TEST_USER_163 } from './dovecot.ts';

/** 扮演 Claude（或 ChatGPT）和坐在电脑前的用户：点「连接」、填授权页、拿到令牌、调用工具。 */

export const CLAUDE = 'https://claude.ai/api/mcp/auth_callback';
/** ChatGPT 的两种回调：固定的，和每个连接各自带编号的。 */
export const CHATGPT = ['https://chatgpt.com/connector_platform_oauth_redirect', 'https://chatgpt.com/connector/oauth/aBc-123_xYz'];

/** 和 Claude 一样的 OAuth 客户端，用 MCP 官方 SDK 实现。 */
export class Browser implements OAuthClientProvider {
  readonly redirectUrl: string;
  visited: URL | null = null;
  info: OAuthClientInformationMixed | undefined;
  saved: OAuthTokens | undefined;
  verifier = '';

  constructor(redirectUrl = CLAUDE) {
    this.redirectUrl = redirectUrl;
  }
  get clientMetadata(): OAuthClientMetadata {
    return { client_name: 'Claude', redirect_uris: [this.redirectUrl], token_endpoint_auth_method: 'none', grant_types: ['authorization_code', 'refresh_token'], response_types: ['code'] };
  }
  state = (): string => 'state-123';
  clientInformation = (): OAuthClientInformationMixed | undefined => this.info;
  saveClientInformation = (info: OAuthClientInformationMixed): void => void (this.info = info);
  tokens = (): OAuthTokens | undefined => this.saved;
  saveTokens = (tokens: OAuthTokens): void => void (this.saved = tokens);
  redirectToAuthorization = (url: URL): void => void (this.visited = url);
  saveCodeVerifier = (verifier: string): void => void (this.verifier = verifier);
  codeVerifier = (): string => this.verifier;
}

/** 授权页里藏着的那一项，提交时要原样带回去。 */
export const hidden = (page: string): string => /name="request" value="([^"]+)"/.exec(page)?.[1] ?? '';

/** 点了 Claude 里的「连接」：一直走到授权页打开。 */
export async function openConsent(url: string, browser = new Browser()): Promise<{ browser: Browser; page: string; response: Response; client: Client }> {
  const client = new Client({ name: 'Claude', version: '1' });
  await assert.rejects(client.connect(new StreamableHTTPClientTransport(new URL(url), { authProvider: browser })), UnauthorizedError);
  assert.ok(browser.visited);
  const response = await fetch(browser.visited, { redirect: 'manual' });
  return { browser, page: await response.text(), response, client };
}

/** 填好授权页并提交。base 是连接器的网址：QQ 邮箱的就是网站本身，163 邮箱的在 /163 下面。 */
export async function submit(base: string, page: string, fields: Record<string, string>, headers: Record<string, string> = {}): Promise<Response> {
  const address = new URL(base).pathname.startsWith('/163') ? TEST_USER_163 : TEST_USER;
  return await fetch(`${base}/authorize`, {
    method: 'POST',
    redirect: 'manual',
    headers: { origin: new URL(base).origin, ...headers },
    body: new URLSearchParams({ request: hidden(page), time_zone: 'Asia/Shanghai', address, auth_code: TEST_CODE, organize: '1', ...fields }),
  });
}

export async function connect(base: string, fields: Record<string, string> = {}, path = '/mcp', browser = new Browser()): Promise<{ client: Client; browser: Browser; page: string }> {
  const { page } = await openConsent(`${base}${path}`, browser);
  const response = await submit(base, page, fields);
  const location = new URL(response.headers.get('location') ?? 'about:blank');
  assert.equal(response.status, 303);
  assert.equal(`${location.origin}${location.pathname}`, browser.redirectUrl);
  assert.equal(location.searchParams.get('state'), 'state-123');
  assert.equal(location.searchParams.get('iss'), base);
  const transport = new StreamableHTTPClientTransport(new URL(`${base}${path}`), { authProvider: browser });
  await transport.finishAuth(location.searchParams.get('code')!);
  const client = new Client({ name: 'Claude', version: '1' });
  await client.connect(new StreamableHTTPClientTransport(new URL(`${base}${path}`), { authProvider: browser }));
  return { client, browser, page };
}

export const textOf = (result: unknown): string => ((result as { content: { text?: string }[] }).content ?? []).map((item) => item.text ?? '').join('\n');
