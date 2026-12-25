import { createServer, type IncomingMessage, type Server, type ServerResponse } from 'node:http';
import { Readable } from 'node:stream';
import type { App } from './app.ts';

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
  const result = await app.handle(request, incoming.socket.remoteAddress ?? 'unknown');
  outgoing.writeHead(result.status, Object.fromEntries(result.headers));
  outgoing.end(method === 'HEAD' || !result.body ? undefined : Buffer.from(await result.arrayBuffer()));
}
