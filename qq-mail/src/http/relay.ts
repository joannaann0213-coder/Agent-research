import { setTimeout as sleep } from 'node:timers/promises';
import type { Sealer } from '../auth/seal.ts';
import { MailError } from '../errors.ts';

/**
 * 网站在 Vercel 上的另外几份，和主程序完全一样，由 scripts/build.mjs 生成。它们各在各的机器上运行，
 * 网络出口也不同。份数越多，越容易碰到连得上的；免费版一个网站最多放 12 份，这里放满。
 */
export const HELPERS = [2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12].map((number) => `/api/m${number}`);

/** 要连的是哪台收信服务器。 */
export interface Target {
  /** 是哪种邮箱的。 */
  base: string;
  /** 邮箱地址 @ 后面的部分。同一家的几个后缀，服务器不一样。不写就是默认的那个。 */
  domain?: string;
}

/** 交给另一台机器的东西，正文另外放。没有 work 就只是问它能不能连上。 */
export interface Parcel extends Target {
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
/** 前一台过了这么久还没答复，就接着问下一台。多数时候问两三台就够，不用全部叫醒。 */
const ASK_NEXT_MS = 300;

export const LIMITS = {
  /** 问一台能不能连上，最多等多久。 */
  askTimeout: 5_000,
  /** 从开始转交算起，最多等多久。平台到 60 秒会直接切断请求，要赶在那之前如实说不知道办成没有。 */
  timeout: 50_000,
};

interface RelayOptions extends Partial<typeof LIMITS> {
  /** 从哪个网址找别的机器。不写就用访问者打开的那个。 */
  home?: string | null;
}

/**
 * 有的机器连不上 163 的收信服务器。遇到时，把还没开始办的请求原样交给另一台机器。
 * 只有对方说「我也连不上，没有办」时才再换一台。交出去以后断了线，不知道办到哪一步，
 * 就报错，不会再交一次，免得一封信发两遍。
 *
 * 2026 年 12 月从 Vercel 香港实测：一半以上的机器连不上。一台机器要么一直连得上，要么一直连不上，
 * 换地址、过几分钟再试、结束程序让它重新启动（还是在原来那台机器上）都没用。闲置十来分钟以后，
 * 平台才会换成新的机器。
 */
export class Relay {
  private readonly sealer: Sealer;
  private readonly helpers: string[];
  private readonly options: Required<RelayOptions>;
  /** 上次办成的那台，下次先找它。 */
  private last: string | null = null;

  constructor(sealer: Sealer, helpers: string[], options: RelayOptions = {}) {
    this.sealer = sealer;
    this.helpers = helpers;
    this.options = { home: null, ...LIMITS, ...options };
  }

  isHelper(pathname: string): boolean {
    return this.helpers.includes(pathname);
  }

  /** 有没有哪台机器能连上。 */
  async anyone(origin: string, target: Target): Promise<boolean> {
    // 等答复的时候，别的请求可能会改 last，所以先记下来
    const tried = this.last;
    if (tried && (await this.ask(origin, target, tried))) return true;
    for await (const helper of this.able(origin, target, tried)) {
      this.last = helper;
      return true;
    }
    if (this.last === tried) this.last = null;
    return false;
  }

  /** 交给另一台机器办，返回它的答复。哪一台都连不上时返回 null。 */
  async handOver(origin: string, target: Target, request: Request, body: string, ip: string): Promise<Response | null> {
    const started = Date.now();
    const { pathname, search } = new URL(request.url);
    const headers: Record<string, string> = {};
    for (const name of NEEDED) {
      const value = request.headers.get(name);
      if (value !== null) headers[name] = value;
    }
    const parcel: Parcel = { ...target, work: { url: `${origin}${pathname}${search}`, headers, ip } };
    // 上次办成的那台不用先问，它连不上的话会退回来
    const tried = this.last;
    let answer = tried ? await this.give(origin, tried, parcel, body, started) : null;
    if (!answer) {
      for await (const helper of this.able(origin, target, tried)) {
        answer = await this.give(origin, helper, parcel, body, started);
        if (answer) break;
      }
    }
    if (answer) return answer;
    if (this.last === tried) this.last = null;
    console.warn(`no machine can reach the mail server: ${pathname}, ${Date.now() - started} ms`);
    return null;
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
  private async give(origin: string, helper: string, parcel: Parcel, body: string, started: number): Promise<Response | null> {
    const left = Math.max(started + this.options.timeout - Date.now(), 1_000);
    const answer = await this.post(origin, helper, parcel, body, left).catch(() => null);
    const outcome = answer?.headers.get(OUTCOME);
    if (outcome === 'refused') return null;
    // 收完整了才算数，免得把断在半路的答复交给用户
    const content = outcome === 'done' ? await answer!.arrayBuffer().catch(() => null) : null;
    if (!answer || !content) {
      this.last = null;
      console.warn(`interrupted: ${helper} (${answer?.status ?? 'no answer'}), ${Date.now() - started} ms`);
      throw new MailError('timeout', '和邮件服务器的连接中断了，请再试一次。');
    }
    this.last = helper;
    console.info(`handed over: ${new URL(parcel.work!.url).pathname} to ${helper}, ${Date.now() - started} ms`);
    const headers = [...answer.headers].filter(([name]) => name !== OUTCOME && !PLATFORM.test(name));
    return new Response(content.byteLength > 0 ? content : null, { status: answer.status, headers });
  }

  /** 问哪台能连上，谁先说能就先用谁。前一台说不能，或者一会儿没答复，就接着问下一台。 */
  private async *able(origin: string, target: Target, tried: string | null): AsyncGenerator<string> {
    // 刚试过的那台放到最后：一份程序可能同时开着几台机器，再问一次可能是另一台
    const rest = this.helpers.filter((helper) => helper !== tried);
    if (tried) rest.push(tried);
    const asked = new Map<string, Promise<{ helper: string; able: boolean }>>();
    while (rest.length > 0 || asked.size > 0) {
      const next = rest.shift();
      if (next) asked.set(next, this.ask(origin, target, next).then((able) => ({ helper: next, able })));
      const answer = await Promise.race([...asked.values(), ...(rest.length > 0 ? [sleep(ASK_NEXT_MS, null)] : [])]);
      if (!answer) continue;
      asked.delete(answer.helper);
      if (answer.able) yield answer.helper;
    }
  }

  private async ask(origin: string, { base, domain }: Target, helper: string): Promise<boolean> {
    try {
      const parcel: Parcel = { base, ...(domain ? { domain } : {}) };
      return (await this.post(origin, helper, parcel, '', this.options.askTimeout)).headers.get(OUTCOME) === 'done';
    } catch {
      return false;
    }
  }

  private async post(origin: string, helper: string, parcel: Parcel, body: string, timeout: number): Promise<Response> {
    const headers = {
      [PARCEL]: this.sealer.seal('parcel', { ...parcel }, 60),
      'content-type': 'text/plain; charset=utf-8',
      'accept-encoding': 'identity',
      // 平台会在两次请求之间冻结机器，留着的连接醒来时可能早就断了，一用就出错。所以每次都用新的
      connection: 'close',
    };
    return await fetch(`${this.options.home ?? origin}${helper}`, { method: 'POST', redirect: 'manual', headers, body, signal: AbortSignal.timeout(timeout) });
  }
}
