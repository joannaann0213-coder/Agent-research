/** 简单的计数限流，只在内存里。用来拦住反复试授权码的人。 */
export class RateLimit {
  private readonly hits = new Map<string, { count: number; until: number }>();
  private readonly max: number;
  private readonly windowMs: number;

  constructor(max: number, windowMs: number) {
    this.max = max;
    this.windowMs = windowMs;
  }

  /** 记一次；超过次数返回 false。 */
  take(key: string): boolean {
    const now = Date.now();
    if (this.hits.size > 10_000) for (const [id, entry] of this.hits) if (entry.until <= now) this.hits.delete(id);
    if (this.hits.size > 20_000) this.hits.clear();
    const entry = this.hits.get(key);
    if (!entry || entry.until <= now) {
      this.hits.set(key, { count: 1, until: now + this.windowMs });
      return true;
    }
    entry.count++;
    return entry.count <= this.max;
  }

  reset(key: string): void {
    this.hits.delete(key);
  }
}
