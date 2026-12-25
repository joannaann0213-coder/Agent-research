import { Readable } from 'node:stream';
import { pathToFileURL } from 'node:url';

/**
 * 扩展由别的程序加载，而不是单独启动的情形：Claude 桌面版用自带的环境运行扩展，
 * 标准输入输出由它转交。这里的输出只留一个 write，看程序会不会依赖别的。
 */
const stdin = new Readable({ read() {} });
const stdout = { write: (data) => process.send(String(data)) };
Object.defineProperty(process, 'stdin', { get: () => stdin });
Object.defineProperty(process, 'stdout', { get: () => stdout });
process.on('message', (data) => stdin.push(data));

// 去掉自己，让被加载的程序看到的启动参数和单独运行时一样
process.argv.splice(1, 1);
await import(pathToFileURL(process.argv[1]).href);
