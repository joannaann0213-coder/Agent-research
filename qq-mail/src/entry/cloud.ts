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
  // 不再接新请求，等手头的事（比如正在发的信）办完再退出。Docker 默认 10 秒后会强行停止，所以最多等 9 秒
  const stop = (): void => {
    setTimeout(() => process.exit(0), 9000).unref();
    server.close(() => void app.close().finally(() => process.exit(0)));
    setInterval(() => server.closeIdleConnections(), 100);
  };
  process.once('SIGINT', stop);
  process.once('SIGTERM', stop);
}
