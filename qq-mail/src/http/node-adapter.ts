import { createServer, type IncomingMessage, type Server, type ServerResponse } from 'node:http';
import { BlockList, isIP } from 'node:net';
import { Readable } from 'node:stream';
import type { App } from './app.ts';

const INTERNAL = new BlockList();
for (const [network, bits] of [['127.0.0.0', 8], ['10.0.0.0', 8], ['172.16.0.0', 12], ['192.168.0.0', 16], ['169.254.0.0', 16], ['100.64.0.0', 10]] as const) INTERNAL.addSubnet(network, bits, 'ipv4');
for (const [network, bits] of [['::1', 128], ['fc00::', 7], ['fe80::', 10]] as const) INTERNAL.addSubnet(network, bits, 'ipv6');

const isInternal = (address: string): boolean => INTERNAL.check(address, isIP(address) === 6 ? 'ipv6' : 'ipv4');

/** 去掉端口、方括号和 IPv4 的 IPv6 写法。 */
const bareAddress = (address: string): string =>
  address
    .trim()
    .replace(/^\[([^\]]*)\](?::\d+)?$/, '$1')
    .replace(/^(\d+\.\d+\.\d+\.\d+):\d+$/, '$1')
    .replace(/^::ffff:(?=\d+\.)/i, '');

/**
 * 访问者的地址，用来限制尝试次数。服务前面通常有一层负责 https 的程序，连过来的都是它的地址，
 * 真正的访问者由它写在 X-Forwarded-For 的最后面。只有从本机或内网连过来时才看，而且只看最后这一个，
 * 前面的可能是访问者自己编的。前面有两层代理时大家会共用一份次数，宁可这样也不信编的地址。
 */
export function visitorAddress(direct: string | undefined, forwarded: string | undefined): string {
  const peer = bareAddress(direct ?? '');
  if (isIP(peer) === 0) return 'unknown';
  if (!isInternal(peer)) return peer;
  const last = bareAddress((forwarded ?? '').split(',').at(-1)!);
  return isIP(last) === 0 ? peer : last;
}

/** 把标准的 Request/Response 接到 Node 自带的网页服务器上，给 Docker 部署和测试用。 */
export function createNodeServer(app: App): Server {
  const server = createServer((request, response) => {
    void respond(app, request, response).catch(() => {
      if (!response.headersSent) response.writeHead(500);
      response.end();
    });
  });
  server.requestTimeout = 60_000;
  server.headersTimeout = 20_000;
  return server;
}

async function respond(app: App, incoming: IncomingMessage, outgoing: ServerResponse): Promise<void> {
  const method = incoming.method ?? 'GET';
  const host = /^[\w.-]+(?::\d+)?$|^\[[\da-f:]+\](?::\d+)?$/i.test(incoming.headers.host ?? '') ? incoming.headers.host! : 'localhost';
  let url: URL;
  try {
    url = new URL(incoming.url ?? '/', `http://${host}`);
  } catch {
    outgoing.writeHead(400).end();
    return;
  }
  const headers = new Headers();
  for (const [name, value] of Object.entries(incoming.headers)) {
    if (value === undefined || name.startsWith(':')) continue;
    for (const item of Array.isArray(value) ? value : [value]) headers.append(name, item);
  }
  const hasBody = method !== 'GET' && method !== 'HEAD';
  const request = new Request(url, {
    method,
    headers,
    ...(hasBody ? { body: Readable.toWeb(incoming) as ReadableStream<Uint8Array>, duplex: 'half' } : {}),
  } as RequestInit);
  const result = await app.handle(request, visitorAddress(incoming.socket.remoteAddress, headers.get('x-forwarded-for') ?? undefined));
  outgoing.writeHead(result.status, Object.fromEntries(result.headers));
  outgoing.end(method === 'HEAD' || !result.body ? undefined : Buffer.from(await result.arrayBuffer()));
}
