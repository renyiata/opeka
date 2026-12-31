import { config } from "../src/config.ts";
import type { Point, Route } from "../src/messages.ts";
import { mulberry } from "../src/random.ts";
import type { Position, Step } from "./clock.ts";

/**
 * A copy of RouteGenerator.kt for the browser preview only: the app always sends finished routes. A test compares both
 * with the samples that the Kotlin version wrote. Change both together.
 */
export function makeRoute(steps: Step[], position: Position, intensity: number, seed: number, speedMps = config.speedMps): Route {
  const { stretches, isKnown } = stretchesOf(steps, position);
  const meters = (ms: number) => (ms / 1000) * speedMps;
  const endM = meters(stretches.at(-1)!.toMs);
  const finish = finishMs(steps, stretches, position);
  return {
    version: 1,
    seed,
    speedMps,
    fromM: meters(stretches[0]!.fromMs),
    endM,
    startM: isKnown ? round(meters(startMs(steps, stretches))) : null,
    finishM: finish === null ? null : round(meters(finish)),
    slopes: slopesOf(stretches, intensity, speedMps),
    headings: headingsOf(seed, endM + 2 * config.viewM),
    scenery: sceneryOf(seed, endM, speedMps),
    intervals: stretches.filter((it) => steps[it.step]?.role === "WORK" && it.isStart).map((it) => round(meters(it.fromMs))),
  };
}

interface Stretch {
  step: number;
  fromMs: number;
  toMs: number;
  fromPct: number;
  toPct: number;
  isStart: boolean;
}

const round = (value: number) => Math.round(value * 1000) / 1000;

function stretchesOf(steps: Step[], position: Position) {
  const stretches: Stretch[] = [];
  const isKnown = position.doneStepsMs.length === position.stepIndex;
  let ms = 0;
  if (isKnown) {
    position.doneStepsMs.forEach((done, index) => {
      const step = steps[index]!;
      const toPct = step.fromPct + (step.toPct - step.fromPct) * Math.min(1, done / (step.seconds * 1000));
      stretches.push({ step: index, fromMs: ms, toMs: ms + done, fromPct: step.fromPct, toPct, isStart: true });
      ms += done;
    });
  } else {
    ms = position.workoutMs - position.stepElapsedMs;
  }
  for (let index = position.stepIndex; index < steps.length; index++) {
    const step = steps[index]!;
    const isNow = index === position.stepIndex;
    const fullMs = isNow ? position.stepDurationMs : step.seconds * 1000;
    const lineMs = isNow ? position.lineFromMs : 0;
    const linePct = lineMs > 0 ? position.lineFromPct : step.fromPct;
    if (lineMs > 0) stretches.push({ step: index, fromMs: ms, toMs: ms + lineMs, fromPct: step.fromPct, toPct: linePct, isStart: true });
    stretches.push({ step: index, fromMs: ms + lineMs, toMs: ms + fullMs, fromPct: linePct, toPct: step.toPct, isStart: lineMs === 0 });
    ms += fullMs;
  }
  return { stretches, isKnown };
}

function startMs(steps: Step[], stretches: Stretch[]) {
  const first = steps.findIndex((step) => step.role !== "WARMUP");
  const warmup = first < 0 ? steps.length : first;
  return stretches.findLast((it) => it.step < warmup)?.toMs ?? 0;
}

function finishMs(steps: Step[], stretches: Stretch[], position: Position) {
  const lastOf = (role: Step["role"]) => steps.findLastIndex((step) => step.role === role);
  if (lastOf("TEST") >= position.stepIndex) return null;
  const last = [lastOf("TEST"), lastOf("WORK"), lastOf("STEADY")].find((index) => index >= 0) ?? steps.length - 1;
  return stretches.findLast((it) => it.step === last)?.toMs ?? null;
}

function slopesOf(stretches: Stretch[], intensity: number, speedMps: number): Point[] {
  const { levelAtPct, perPct, min, max } = config.slope;
  const road = stretches.filter((it) => it.toMs > it.fromMs);
  if (road.length === 0) return [{ m: round((stretches.at(-1)!.toMs / 1000) * speedMps), value: 0 }];
  const length = (it: Stretch) => it.toMs - it.fromMs;
  const pct = (it: Stretch, ms: number) => ((it.fromPct + ((it.toPct - it.fromPct) * (ms - it.fromMs)) / length(it)) * intensity) / 100;
  const slope = (value: number) => Math.min(max, Math.max(min, (value - levelAtPct) * perPct));
  const joins = road.slice(1).map((it, i) => Math.min(config.joinSeconds * 500, Math.min(length(road[i]!), length(it)) / 2));
  const points: Point[] = [];
  const add = (ms: number, value: number) => {
    const m = round((ms / 1000) * speedMps);
    if (points.at(-1)?.m !== m) points.push({ m, value: round(value) });
  };
  road.forEach((it, i) => {
    const from = it.fromMs + (joins[i - 1] ?? 0);
    const to = it.toMs - (joins[i] ?? 0);
    const [a, b] = [pct(it, from), pct(it, to)];
    add(from, slope(a));
    [min, max]
      .map((limit) => levelAtPct + limit / perPct)
      .filter((limit) => a !== b && limit > Math.min(a, b) && limit < Math.max(a, b))
      .map((limit) => from + ((to - from) * (limit - a)) / (b - a))
      .sort((x, y) => x - y)
      .forEach((ms) => add(ms, slope(pct(it, ms))));
    add(to, slope(b));
  });
  return points;
}

function headingsOf(seed: number, untilM: number): Point[] {
  const { minM, maxM, maxDeg, straightPart } = config.bends;
  const random = mulberry(seed);
  const points: Point[] = [{ m: 0, value: 0 }, { m: minM / 2, value: 0 }];
  while (points.at(-1)!.m < untilM) {
    const last = points.at(-1)!;
    const length = minM + random() * (maxM - minM);
    const isStraight = random() < straightPart;
    const heading = (random() * 2 - 1) * maxDeg;
    points.push({ m: round(last.m + length), value: isStraight ? last.value : round(heading) });
  }
  return points;
}

function sceneryOf(seed: number, untilM: number, speedMps: number): Point[] {
  const { minMinutes, maxMinutes, kinds } = config.scenery;
  const random = mulberry(seed ^ 0x5ce4e);
  const points: Point[] = [{ m: 0, value: Math.floor(random() * kinds) }];
  while (true) {
    const last = points.at(-1)!;
    const minutes = minMinutes + random() * (maxMinutes - minMinutes);
    const m = round(last.m + minutes * 60 * speedMps);
    const value = (last.value + 1 + Math.floor(random() * (kinds - 1))) % kinds;
    if (m >= untilM) return points;
    points.push({ m, value });
  }
}
