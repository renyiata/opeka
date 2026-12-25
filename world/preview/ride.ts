import { config } from "../src/config.ts";
import type { ToView } from "../src/messages.ts";
import { Clock, type Step } from "./clock.ts";
import { makeRoute } from "./generator.ts";

export type Status = "Ready" | "Riding" | "Paused" | "Cadence too low" | "Reconnecting" | "Ride ended";

/** The app's tick, so the preview gets messages as often as the tablet. */
const TICK_MS = 250;

/** A ride without a trainer. It sends the view what the app will send, and nothing more. */
export class FakeRide {
  readonly clock: Clock;
  readonly seed: number;
  intensity = 100;
  status: Status = "Ready";
  onTarget = true;
  private readonly send: (message: ToView) => void;
  private waitingMs = 0;

  constructor(steps: Step[], seed: number, send: (message: ToView) => void) {
    this.clock = new Clock(steps);
    this.seed = seed;
    this.send = send;
    this.sendRoute();
    this.sendState();
  }

  get route() {
    return makeRoute(this.clock.steps, this.clock.position, this.intensity, this.seed);
  }

  get m() {
    return (this.clock.position.workoutMs / 1000) * config.speedMps;
  }

  get isMoving() {
    return this.status === "Riding" || this.status === "Cadence too low";
  }

  private get inRamp() {
    return this.clock.step?.role === "TEST";
  }

  advance(ms: number) {
    this.waitingMs += ms;
    if (this.waitingMs < TICK_MS) return;
    if (this.isMoving) {
      const wasInRamp = this.inRamp;
      this.clock.advance(this.waitingMs);
      if (wasInRamp && !this.inRamp) this.sendRoute();
      if (this.clock.isOver) this.status = "Ride ended";
    }
    this.waitingMs = 0;
    this.sendState();
  }

  set(status: Status) {
    if (this.status === "Ride ended") return;
    // As in the app: in the ramp of a test, a pause or a low cadence ends the ramp and releases resistance.
    const endsRamp = this.inRamp && (status === "Paused" || status === "Cadence too low");
    if (endsRamp) this.endRamp();
    this.status = endsRamp ? "Cadence too low" : status;
    this.sendState();
  }

  skip() {
    if (this.inRamp) this.endRamp();
    else this.clock.skip();
    if (this.clock.isOver) this.status = "Ride ended";
    this.sendRoute();
    this.sendState();
  }

  extend() {
    if (this.inRamp) return;
    this.clock.extend();
    this.sendRoute();
  }

  changeIntensity(by: number) {
    if (this.clock.steps.some((step) => step.role === "TEST")) return;
    this.intensity = Math.min(120, Math.max(50, this.intensity + by));
    this.sendRoute();
  }

  private endRamp() {
    while (this.inRamp) this.clock.skip();
    this.sendRoute();
  }

  private sendRoute() {
    this.send({ type: "route", route: this.route });
  }

  private sendState() {
    this.send({ type: "state", m: this.m, moving: this.isMoving, onTarget: this.onTarget && this.status === "Riding" });
  }
}
