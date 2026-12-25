import { setTimeout as sleep } from 'node:timers/promises';
import type { Sealer } from '../auth/seal.ts';
import { MailError } from '../errors.ts';

/**
 * 网站在 Vercel 上的另外几份，和主程序完全一样，由 scripts/build.mjs 生成。它们各在各的机器上运行，
 * 网络出口也不同。免费版一个网站最多放 12 份程序。
 */
export const HELPERS = [2, 3, 4, 5, 6, 7, 8, 9, 10].map((number) => `/api/m${number}`);

/** 交给另一台机器的东西，正文另外放。没有 work 就只是问它能不能连上。 */
export interface Parcel {
  /** 是哪种邮箱的。 */
  base: string;
  work?: {
    url: string;
    headers: Record<string, string>;
    /** 访问者的地址，用来限制尝试次数。 */
    ip: string;
  };
}

const PARCEL = 'x-mail-parcel';
const OUTCOME = 'x-mail-outcome';
/** 办事时要看的标头，别的不带。 */
const NEEDED = ['accept', 'authorization', 'content-type', 'mcp-protocol-version', 'mcp-session-id', 'origin'];
/** 平台加上的标头。转回去时去掉，平台会重新加。 */
const PLATFORM = /^(?:x-vercel-.+|age|connection|content-encoding|content-length|date|keep-alive|server|strict-transport-security|transfer-encoding)$/;
const ASK_TIMEOUT_MS = 5_000;
/** 前一台过了这么久还没答复，就接着问下一台。多数时候问两三台就够，不用全部叫醒。 */
const ASK_NEXT_MS = 300;

/**
 * 有的机器连不上 163 的收信服务器。遇到时，把还没开始办的请求原样交给另一台机器。
 * 只有对方说「我也连不上，没有办」时才再换一台。交出去以后断了线，不知道办到哪一步，
 * 就报错，不会再交一次，免得一封信发两遍。
 *
 * 2026 年 12 月从 Vercel 香港实测：大约三台里有两台连不上，换地址、隔几分钟再试都没用，换一台机器就行。
 */
export class Relay {
  private readonly sealer: Sealer;
  private readonly helpers: string[];
  /** 上次办成的那台，下次先找它。 */
  private last: string | null = null;

  constructor(sealer: Sealer, helpers: string[]) {
    this.sealer = sealer;
    this.helpers = helpers;
  }

  isHelper(pathname: string): boolean {
    return this.helpers.includes(pathname);
  }

  /** 有没有哪台机器能连上。 */
  async anyone(origin: string, base: string): Promise<boolean> {
    if (this.last && (await this.ask(origin, base, this.last))) return true;
    for await (const helper of this.able(origin, base, 1)) {
      this.last = helper;
      return true;
    }
    this.last = null;
    return false;
  }

  /** 交给另一台机器办，返回它的答复。哪一台都连不上时返回 null。 */
  async handOver(origin: string, base: string, request: Request, body: string, ip: string): Promise<Response | null> {
    const started = Date.now();
    const { pathname, search } = new URL(request.url);
    const headers: Record<string, string> = {};
    for (const name of NEEDED) {
      const value = request.headers.get(name);
      if (value !== null) headers[name] = value;
    }
    const parcel: Parcel = { base, work: { url: `${origin}${pathname}${search}`, headers, ip } };
    // 上次办成的那台不用先问，它连不上的话会退回来
    let answer = this.last ? await this.give(origin, this.last, parcel, body) : null;
    if (!answer) {
      // 说「连不上」的机器会换掉，所以都说连不上时再问一遍，问到的是新的一批
      for await (const helper of this.able(origin, base, 2)) {
        answer = await this.give(origin, helper, parcel, body);
        if (answer) break;
      }
    }
    if (!answer) {
      this.last = null;
      console.warn(`no machine can reach the mail server: ${pathname}, ${Date.now() - started} ms`);
      return null;
    }
    console.info(`handed over: ${pathname} to ${this.last}, ${Date.now() - started} ms`);
    return new Response(answer.body, { status: answer.status, headers: [...answer.headers].filter(([name]) => name !== OUTCOME && !PLATFORM.test(name)) });
  }

  /** 拆开别的机器交来的东西。不是这个网站自己封的，返回 null。 */
  open(request: Request): Parcel | null {
    return this.sealer.open<Parcel>('parcel', request.headers.get(PARCEL));
  }

  /** 这台也连不上，退回去。什么都没有办，所以对方可以放心再交给别的机器。 */
  refuse(): Response {
    return new Response(null, { status: 503, headers: { [OUTCOME]: 'refused' } });
  }

  /** 办完了。没有这个记号的答复，不是程序给的，是平台报的错。 */
  done(answer: Response): Response {
    answer.headers.set(OUTCOME, 'done');
    return answer;
  }

  /** 交给这一台。它退回来时返回 null；没有正常答复就报错。 */
  private async give(origin: string, helper: string, parcel: Parcel, body: string): Promise<Response | null> {
    const answer = await this.post(origin, helper, parcel, body).catch(() => null);
    const outcome = answer?.headers.get(OUTCOME);
    if (outcome === 'refused') return null;
    if (!answer || outcome !== 'done') {
      this.last = null;
      console.warn(`interrupted: ${helper} (${answer?.status ?? 'no answer'})`);
      throw new MailError('timeout', '和邮件服务器的连接中断了，请再试一次。');
    }
    this.last = helper;
    return answer;
  }

  /** 问哪台能连上，谁先说能就先用谁。前一台说不能，或者一会儿没答复，就接着问下一台。上次那台刚试过，第一遍不问。 */
  private async *able(origin: string, base: string, rounds: number): AsyncGenerator<string> {
    for (let round = 1; round <= rounds; round++) {
      const rest = this.helpers.filter((helper) => round > 1 || helper !== this.last);
      const asked = new Map<string, Promise<{ helper: string; able: boolean }>>();
      while (rest.length > 0 || asked.size > 0) {
        const next = rest.shift();
        if (next) asked.set(next, this.ask(origin, base, next).then((able) => ({ helper: next, able })));
        const answer = await Promise.race([...asked.values(), ...(rest.length > 0 ? [sleep(ASK_NEXT_MS, null)] : [])]);
        if (!answer) continue;
        asked.delete(answer.helper);
        if (answer.able) yield answer.helper;
      }
    }
  }

  private async ask(origin: string, base: string, helper: string): Promise<boolean> {
    try {
      return (await this.post(origin, helper, { base }, '', AbortSignal.timeout(ASK_TIMEOUT_MS))).headers.get(OUTCOME) === 'done';
    } catch {
      return false;
    }
  }

  private async post(origin: string, helper: string, parcel: Parcel, body: string, signal: AbortSignal | null = null): Promise<Response> {
    const headers = { [PARCEL]: this.sealer.seal('parcel', { ...parcel }, 60), 'content-type': 'text/plain; charset=utf-8', 'accept-encoding': 'identity' };
    return await fetch(`${origin}${helper}`, { method: 'POST', redirect: 'manual', headers, body, signal });
  }
}
