import { Worker } from 'node:worker_threads';
import type { PdfJob, PdfMessage } from '../pdf/worker.ts';

export interface PdfText {
  /** 每页的文字。空字符串表示这一页没有文字，null 表示这一页读不出来。 */
  pages: (string | null)[];
  /** 文件实际有多少页。pages 可能更少：页数太多，或者读到一半超时。 */
  total: number;
}

export type PdfFailure = 'password' | 'broken' | 'slow';

const LIMITS = { maxPages: 300, maxChars: 1_000_000, timeMs: 15_000, heapMb: 512, memoryBytes: 800_000_000 };

// 打包后和主程序放在同一个文件夹里
const WORKER = new URL(import.meta.url.endsWith('.ts') ? '../pdf/worker.ts' : './pdf.mjs', import.meta.url);

let queue: Promise<unknown> = Promise.resolve();

/** 取出 PDF 里的文字。一次只读一个文件，免得同时读几个把内存用光。 */
export function readPdf(bytes: Buffer, limits: Partial<typeof LIMITS> = {}): Promise<PdfText | PdfFailure> {
  const result = queue.then(() => run(bytes, { ...LIMITS, ...limits })).catch((): PdfFailure => 'broken');
  queue = result;
  return result;
}

function run(bytes: Buffer, limits: typeof LIMITS): Promise<PdfText | PdfFailure> {
  return new Promise((resolve) => {
    const pages: PdfText['pages'] = [];
    let total = 0;
    let settled = false;
    const job: PdfJob = { data: new Uint8Array(bytes), maxPages: limits.maxPages, maxChars: limits.maxChars };
    // 不把环境变量传进去，里面有授权码；它打印的内容也不能混进主程序的输出
    const worker = new Worker(WORKER, { workerData: job, env: {}, stdout: true, stderr: true, resourceLimits: { maxOldGenerationSizeMb: limits.heapMb } });
    const before = process.memoryUsage.rss();
    const deadline = Date.now() + limits.timeMs;
    const watch = setInterval(() => {
      if (Date.now() > deadline || process.memoryUsage.rss() - before > limits.memoryBytes) finish('slow');
    }, 200);
    const finish = (failure: PdfFailure): void => {
      if (settled) return;
      settled = true;
      clearInterval(watch);
      void worker.terminate();
      resolve(pages.length > 0 ? { pages, total } : failure);
    };
    worker.on('message', (message: PdfMessage) => {
      if (message.type === 'pages') total = message.total;
      else if (message.type === 'page') pages.push(message.text);
      else finish(message.reason);
    });
    worker.on('error', () => finish('broken'));
    worker.on('exit', () => finish('broken'));
  });
}
