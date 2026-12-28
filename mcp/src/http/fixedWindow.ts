/**
 * Counts calls per key in a fixed window of time. In memory, because there is one sidecar and a
 * restart may reset the counts.
 */
export class FixedWindowCounter {
  private readonly windows = new Map<string, { count: number; resetAt: number }>();

  constructor(
    private readonly limit: number,
    private readonly windowMs: number,
    private readonly now: () => number = Date.now,
  ) {}

  /** A refused call does not count. */
  tryConsume(key: string): { ok: true } | { ok: false; retryAfterSeconds: number } {
    const t = this.now();
    if (this.windows.size > 10_000) {
      for (const [k, w] of this.windows) if (w.resetAt <= t) this.windows.delete(k);
    }
    let w = this.windows.get(key);
    if (!w || w.resetAt <= t) {
      w = { count: 0, resetAt: t + this.windowMs };
      this.windows.set(key, w);
    }
    if (w.count >= this.limit) {
      return { ok: false, retryAfterSeconds: Math.ceil((w.resetAt - t) / 1000) };
    }
    w.count += 1;
    return { ok: true };
  }
}
