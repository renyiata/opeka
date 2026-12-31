/**
 * The level of detail (VIEW-14). 0 is everything. Each level leaves out more: 1 the particles and half of the rain or
 * snow, 2 also the shadows and the grass, 3 and 4 some of the resolution.
 */
export const LOWEST = 4;

const WINDOW_S = 2;
/** The lowest share of the target frame rate. Fewer frames than this for two windows is too slow: 52 of 60. */
const LEAST_PART = 0.867;
/** A frame that takes this many times its target time counts as a stutter, and only this many are allowed. */
const LONG_PART = 1.68;
const MOST_LONG = 0.06;
const FIRST_WAIT_S = 60;
const LONGEST_WAIT_S = 900;
/** If the picture gets too slow within this time after more detail, the detail was too much. */
const TRIAL_S = 40;
/** Heat takes longer to return than a slow picture. */
const WARM_TRIAL_S = 600;
const WARM_WAIT_S = 180;

export class Quality {
  level = 0;
  /** The lowest level that the temperature of the tablet allows. */
  private least = 0;
  private frames = 0;
  private long = 0;
  private windowS = 0;
  private slowWindows = 0;
  private goodS = 0;
  private waitS = FIRST_WAIT_S;
  private sinceRaisedS = Number.POSITIVE_INFINITY;
  /** The first window after a change doesn't count, because the change itself takes time. */
  private skips = 1;

  /** Sets the lowest level, because the app reports heat. */
  warm(least: number) {
    const now = Math.min(LOWEST, Math.max(0, least));
    // It got warm again soon after the detail returned, so the next try waits longer.
    if (now > this.least) this.waitS = Math.min(LONGEST_WAIT_S, Math.max(WARM_WAIT_S, this.sinceRaisedS < WARM_TRIAL_S ? this.waitS * 2 : 0));
    // The frames while it was warm say nothing about more detail.
    if (now < this.least) this.goodS = 0;
    this.least = now;
    if (this.level < this.least) this.go(this.least);
  }

  /** Call this for every frame. `aimMs` is the target time of one. */
  tell(tookMs: number, aimMs = 1000 / 60) {
    if (tookMs <= 0) return;
    this.frames++;
    this.windowS += tookMs / 1000;
    if (tookMs > LONG_PART * aimMs) this.long++;
    if (this.windowS < WINDOW_S) return;
    const isSlow = (this.frames / this.windowS) * aimMs < LEAST_PART * 1000 || this.long / this.frames > MOST_LONG;
    const seconds = this.windowS;
    this.frames = this.long = this.windowS = 0;
    if (this.skips > 0) {
      this.skips--;
      return;
    }
    this.sinceRaisedS += seconds;
    this.slowWindows = isSlow ? this.slowWindows + 1 : 0;
    this.goodS = isSlow ? 0 : this.goodS + seconds;
    if (this.slowWindows >= 2 && this.level < LOWEST) {
      // Each failed try makes the next one wait longer, so the picture doesn't keep changing.
      if (this.sinceRaisedS < TRIAL_S) this.waitS = Math.min(LONGEST_WAIT_S, this.waitS * 2);
      this.go(this.level + 1);
    } else if (this.goodS >= this.waitS && this.level > this.least) {
      this.go(this.level - 1);
      this.sinceRaisedS = 0;
    }
  }

  /** Call this after a break in the background, or while a new road blends in. */
  rest() {
    this.frames = this.long = this.windowS = 0;
    this.skips = 1;
  }

  private go(level: number) {
    this.level = level;
    this.slowWindows = this.goodS = 0;
    this.rest();
  }
}
