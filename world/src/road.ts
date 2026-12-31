import { config } from "./config.ts";
import type { Point, Route } from "./messages.ts";

/** The road is calculated at these intervals in meters, and is straight in between. */
export const CELL_M = 4;
/** The number of cells before the start of the ride, for the road behind the vehicle. */
const BEHIND = 50;

/** A position on the road. y is up, and the first direction is -z. */
export interface Place {
  x: number;
  y: number;
  z: number;
  /** In radians. Positive turns right. */
  heading: number;
  /** Rise per meter. */
  slope: number;
  /** Height of the land and the sea far from the road. */
  level: number;
}

export const newPlace = (): Place => ({ x: 0, y: 0, z: 0, heading: 0, slope: 0, level: 0 });

const mix = (a: number, b: number, part: number) => a + (b - a) * part;
export const ease = (part: number) => {
  const p = Math.min(1, Math.max(0, part));
  return p * p * (3 - 2 * p);
};

/** Reads points in order, so a whole road takes one pass. */
function reader(points: Point[], shape: (part: number) => number) {
  let i = 0;
  return (m: number) => {
    while (i < points.length - 1 && points[i + 1]!.m <= m) i++;
    const a = points[i]!;
    const b = points[i + 1];
    return !b || m <= a.m ? a.value : mix(a.value, b.value, shape((m - a.m) / (b.m - a.m)));
  };
}

interface Heights {
  road: Float64Array;
  level: Float64Array;
}

/**
 * The shape of the road. After a skip, an extension or a change of the intensity, the new route blends in, so the road
 * never jumps (VIEW-9). Its bends come only from the seed and stay the same.
 */
export class Road {
  private x = new Float64Array(0);
  private z = new Float64Array(0);
  private headings = new Float64Array(0);
  private from: Heights | null = null;
  private to: Heights = { road: new Float64Array(0), level: new Float64Array(0) };
  private blended = 1;
  private oldFinish: number | null = null;
  private oldStart: number | null = null;
  route: Route | null = null;

  get isBlending() {
    return this.blended < 1;
  }

  /** `atM` is the position of the vehicle: the height there stays the same. */
  setRoute(route: Route, atM: number) {
    const count = BEHIND + Math.ceil((route.endM + 2 * config.viewM) / CELL_M) + 1;
    const isSameWorld = this.route?.seed === route.seed;
    const old = isSameWorld ? this.shown(count) : null;
    const [oldStart, oldFinish] = [this.startM, this.finishM];
    if (!isSameWorld || count > this.x.length) this.plan(route, count);

    const road = new Float64Array(count);
    const slope = reader(route.slopes, (part) => part);
    let last = slope(-BEHIND * CELL_M);
    for (let i = 1; i < count; i++) {
      const now = slope((i - BEHIND) * CELL_M);
      road[i] = road[i - 1]! + (((last + now) / 2) * CELL_M) / 100;
      last = now;
    }
    const cell = Math.min(count - 1, Math.max(0, atM / CELL_M + BEHIND));
    const at = (heights: Float64Array) => mix(heights[Math.floor(cell)]!, heights[Math.ceil(cell)]!, cell % 1);
    const shift = (old ? at(old.road) : 0) - at(road);
    for (let i = 0; i < count; i++) road[i]! += shift;

    this.route = route;
    this.from = old;
    this.to = { road, level: levels(road) };
    this.blended = old ? 0 : 1;
    this.oldStart = old ? oldStart : null;
    this.oldFinish = old ? oldFinish : null;
  }

  update(seconds: number) {
    if (this.blended < 1) this.blended = Math.min(1, this.blended + seconds / config.motion.blendSeconds);
  }

  get startM() {
    return this.line(this.oldStart, this.route?.startM ?? null);
  }

  get finishM() {
    return this.line(this.oldFinish, this.route?.finishM ?? null);
  }

  private line(old: number | null, now: number | null) {
    return old === null || now === null ? now : mix(old, now, ease(this.blended));
  }

  place(m: number, into: Place): Place {
    const last = this.to.road.length - 1;
    const cell = Math.min(last - 1e-6, Math.max(0, m / CELL_M + BEHIND));
    const i = Math.floor(cell);
    const part = cell - i;
    const y0 = this.height("road", i);
    const y1 = this.height("road", i + 1);
    into.x = mix(this.x[i]!, this.x[i + 1]!, part);
    into.z = mix(this.z[i]!, this.z[i + 1]!, part);
    into.y = mix(y0, y1, part);
    into.heading = mix(this.headings[i]!, this.headings[i + 1]!, part);
    into.slope = (y1 - y0) / CELL_M;
    into.level = mix(this.height("level", i), this.height("level", i + 1), part);
    return into;
  }

  private height(kind: keyof Heights, i: number) {
    const now = this.to[kind][i]!;
    return this.from && this.blended < 1 ? mix(this.from[kind][i]!, now, ease(this.blended)) : now;
  }

  /** The current heights, for a road of `count` cells. */
  private shown(count: number): Heights {
    const copy = (kind: keyof Heights) => {
      const last = this.to[kind].length - 1;
      return Float64Array.from({ length: count }, (_, i) => this.height(kind, Math.min(i, last)));
    };
    return { road: copy("road"), level: copy("level") };
  }

  private plan(route: Route, count: number) {
    this.x = new Float64Array(count);
    this.z = new Float64Array(count);
    this.headings = new Float64Array(count);
    const heading = reader(route.headings, ease);
    for (let i = 0; i < count; i++) {
      this.headings[i] = (heading((i - BEHIND) * CELL_M) * Math.PI) / 180;
      if (i === 0) continue;
      const middle = (this.headings[i - 1]! + this.headings[i]!) / 2;
      this.x[i] = this.x[i - 1]! + Math.sin(middle) * CELL_M;
      this.z[i] = this.z[i - 1]! - Math.cos(middle) * CELL_M;
    }
  }
}

/**
 * The land and the sea rise and fall slowly with the road, or the coast would be far below after a long climb. They are
 * always below the visible road.
 */
function levels(road: Float64Array): Float64Array {
  const ahead = Math.ceil((config.viewM + LEVEL_OVER_M + CELL_M) / CELL_M);
  const over = LEVEL_OVER_M / CELL_M;
  const count = road.length;
  // The lowest road from each cell on, with a queue of candidates.
  const lowest = new Float64Array(count);
  const queue: number[] = [];
  let head = 0;
  for (let i = count - 1; i >= 0; i--) {
    while (queue.length > head && road[queue[queue.length - 1]!]! >= road[i]!) queue.pop();
    queue.push(i);
    if (queue[head]! > i + ahead) head++;
    lowest[i] = road[queue[head]!]!;
  }
  const level = new Float64Array(count);
  let sum = lowest[0]! * over;
  for (let i = 0; i < count; i++) {
    sum += lowest[i]! - lowest[Math.max(0, i - over)]!;
    level[i] = sum / over - CLEARANCE_M;
  }
  return level;
}

const LEVEL_OVER_M = 300;
const CLEARANCE_M = 3;
