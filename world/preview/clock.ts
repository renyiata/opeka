export interface Step {
  role: "WARMUP" | "WORK" | "RECOVER" | "COOLDOWN" | "STEADY" | "TEST";
  seconds: number;
  fromPct: number;
  toPct: number;
}

/** The same as WorkoutPosition in app/core. */
export interface Position {
  stepIndex: number;
  stepElapsedMs: number;
  stepDurationMs: number;
  lineFromMs: number;
  lineFromPct: number;
  workoutMs: number;
  doneStepsMs: number[];
}

/** A stand-in for WorkoutClock in app/core, only for the browser preview. */
export class Clock {
  readonly steps: Step[];
  position: Position;

  constructor(steps: Step[]) {
    this.steps = steps;
    this.position = this.startOf(0, 0, []);
  }

  get step() {
    return this.steps[this.position.stepIndex];
  }

  get isOver() {
    return this.position.stepIndex >= this.steps.length;
  }

  get percent(): number | null {
    const step = this.step;
    if (!step) return null;
    const { stepElapsedMs, stepDurationMs, lineFromMs, lineFromPct } = this.position;
    const part = (stepElapsedMs - lineFromMs) / (stepDurationMs - lineFromMs);
    return lineFromPct + (step.toPct - lineFromPct) * Math.min(1, Math.max(0, part));
  }

  advance(ms: number) {
    let left = ms;
    while (!this.isOver) {
      const now = this.position;
      const stepLeft = now.stepDurationMs - now.stepElapsedMs;
      if (left < stepLeft) {
        this.position = { ...now, stepElapsedMs: now.stepElapsedMs + left, workoutMs: now.workoutMs + left };
        return;
      }
      left -= stepLeft;
      this.position = this.startOf(now.stepIndex + 1, now.workoutMs + stepLeft, [...now.doneStepsMs, now.stepDurationMs]);
    }
  }

  skip() {
    const now = this.position;
    if (!this.isOver) this.position = this.startOf(now.stepIndex + 1, now.workoutMs, [...now.doneStepsMs, now.stepElapsedMs]);
  }

  extend() {
    const now = this.percent;
    if (now === null) return;
    this.position = {
      ...this.position,
      stepDurationMs: this.position.stepDurationMs + 60_000,
      lineFromMs: this.position.stepElapsedMs,
      lineFromPct: now,
    };
  }

  private startOf(stepIndex: number, workoutMs: number, doneStepsMs: number[]): Position {
    const step = this.steps[stepIndex];
    return { stepIndex, stepElapsedMs: 0, stepDurationMs: (step?.seconds ?? 0) * 1000, lineFromMs: 0, lineFromPct: step?.fromPct ?? 0, workoutMs, doneStepsMs };
  }
}
