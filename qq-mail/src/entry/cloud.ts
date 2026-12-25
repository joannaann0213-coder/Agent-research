import { createApp } from '../http/app.ts';
import { createNodeServer } from '../http/node-adapter.ts';

/** 云端版入口。Vercel 直接调用 fetch；Docker 用 listen 自己开网页服务器。 */
const app = createApp();

export default {
  fetch: (request: Request): Promise<Response> => app.handle(request, request.headers.get('x-real-ip') ?? 'unknown'),
};

export function listen(port: number, host: string): void {
  const server = createNodeServer(app);
  server.listen(port, host, () => console.log(`QQ 邮箱连接器已启动，端口 ${port}`));
  const stop = (): void => {
    server.close();
    server.closeIdleConnections();
    setTimeout(() => process.exit(0), 5000).unref();
    void app.close().finally(() => process.exit(0));
  };
  process.on('SIGINT', stop);
  process.on('SIGTERM', stop);
}
