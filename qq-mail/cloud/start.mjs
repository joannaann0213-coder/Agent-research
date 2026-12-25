// 不用 Vercel、自己开服务器时的启动入口（Dockerfile 用它）。
import { listen } from './server/index.mjs';

listen(Number(process.env.PORT) || 8080, process.env.HOST || '0.0.0.0');
