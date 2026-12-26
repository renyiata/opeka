/** The most pictures in a second. */
const MOST_FPS = 60;
const SEEN = 32;

/**
 * Says at which refreshes of the display a picture is drawn: at every one up to 70 Hz, and at every second one at 120 Hz.
 * A late timer never skips a picture on a 60 Hz display.
 */
export class Pacer {
  /** Between two refreshes, as seen lately. */
  refreshMs = 1000 / 60;
  isCapped = true;
  private readonly gaps: number[] = [];
  private next = 0;
  private lastMs: number | null = null;
  private dueMs = 0;

  /** Between two pictures, if all goes well. */
  get aimMs() {
    return this.refreshMs * this.every;
  }

  private get every() {
    return this.isCapped ? Math.max(1, Math.ceil(1000 / this.refreshMs / MOST_FPS - 0.17)) : 1;
  }

  /** Call it at every refresh. */
  isDue(nowMs: number): boolean {
    const gap = this.lastMs === null ? 0 : nowMs - this.lastMs;
    this.lastMs = nowMs;
    if (gap > 2 && gap < 100) {
      this.gaps[this.next] = gap;
      this.next = (this.next + 1) % SEEN;
      if (this.next % 8 === 0) this.look();
    }
    if (this.every === 1) {
      this.dueMs = nowMs + this.refreshMs;
      return true;
    }
    if (nowMs < this.dueMs - this.refreshMs / 2) return false;
    const late = nowMs - this.dueMs;
    // It follows the display slowly, so one late call doesn't move all that come after it.
    this.dueMs = late > this.aimMs ? nowMs + this.aimMs : this.dueMs + this.aimMs + 0.1 * late;
    return true;
  }

  /** The average, because late calls and the early ones after them even out. Without the gaps in which a refresh was missed. */
  private look() {
    const middle = [...this.gaps].sort((a, b) => a - b)[Math.floor(this.gaps.length / 2)]!;
    const usual = this.gaps.filter((gap) => gap < 1.6 * middle);
    this.refreshMs = usual.reduce((sum, gap) => sum + gap, 0) / usual.length;
  }

  rest() {
    this.lastMs = null;
    this.dueMs = 0;
  }
}
