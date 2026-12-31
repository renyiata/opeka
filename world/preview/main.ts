import { TOGGLES } from "../src/options.ts";
import type { FromView, ThemeName, TimeOfDay, Weather } from "../src/messages.ts";
import { THEMES } from "../src/themes.ts";
import { View } from "../src/view.ts";
import type { Step } from "./clock.ts";
import { loadModels } from "./load.ts";
import { FakeRide, type Status } from "./ride.ts";
import json from "./samples.json" with { type: "json" };

const find = <T extends HTMLElement>(id: string) => document.getElementById(id) as T;
const workouts = new Map(json.samples.map((sample) => [sample.name, sample.steps as Step[]]));
const asked = new URLSearchParams(location.search);

let performanceText = "--";
function hear(message: FromView) {
  if (message.type === "performance") performanceText = `${message.fps}, slowest ${message.slowestMs} ms`;
  if (message.type === "error") showError(`The 3D view stopped (${message.reason}). In the app, the standard ride screen would show now.`);
}

function showError(text: string) {
  find("error").textContent = text;
  find("error").hidden = false;
}

const canvas = find<HTMLCanvasElement>("view");
let view: View;
try {
  view = new View(canvas, loadModels(), hear);
} catch (error) {
  showError("This browser can't draw 3D. In the app, the standard ride screen would show now.");
  throw error;
}

const options = (id: string, values: readonly string[], chosen: string | null) => {
  const select = find<HTMLSelectElement>(id);
  select.append(...values.map((value) => new Option(value, value, false, value === chosen)));
  return select;
};
const workout = options("workout", [...workouts.keys()], asked.get("workout"));
const theme = options("theme", Object.keys(THEMES), asked.get("theme"));
const time = options("time", [], null);
const weather = options("weather", [], null);
const detail = options("detail", ["auto", "least 2", "least 4"], asked.get("detail"));
const fast = options("fast", ["1", "4", "10", "30"], asked.get("fast"));
let endAsked = false;
let ride = newRide(Number(asked.get("seed") ?? 7));

function newRide(seed: number) {
  endAsked = false;
  return new FakeRide(workouts.get(workout.value)!, seed, (message) => view.receive(message));
}
const setWorld = () =>
  view.receive({ type: "world", theme: theme.value as ThemeName, time: time.value as TimeOfDay, weather: weather.value as Weather, least: Number(detail.value.split(" ")[1] ?? 0), preset: asked.get("preset") === "low" ? "low" : "high", off: TOGGLES.filter((one) => (asked.get("off") ?? "").split(",").includes(one)) });
function setTheme() {
  const { times, weathers } = THEMES[theme.value as ThemeName];
  const fill = (select: HTMLSelectElement, values: readonly string[], name: string) => {
    const chosen = values.find((one) => one === (select.value || asked.get(name))) ?? values[0]!;
    select.replaceChildren(...values.map((one) => new Option(one, one, false, one === chosen)));
  };
  fill(time, times, "time");
  fill(weather, weathers, "weather");
  setWorld();
}
workout.addEventListener("change", () => (ride = newRide(ride.seed + 1)));
theme.addEventListener("change", setTheme);
time.addEventListener("change", setWorld);
weather.addEventListener("change", setWorld);
detail.addEventListener("change", setWorld);
find("again").addEventListener("click", () => (ride = newRide(ride.seed + 1)));
setTheme();

const buttons: { text: () => string; act: () => void; isOn?: () => boolean }[] = [
  { text: () => (ride.isMoving ? "Pause" : ride.status === "Ready" ? "Start" : "Resume"), act: () => ride.set(ride.isMoving ? "Paused" : "Riding") },
  { text: () => "Skip", act: () => ride.skip() },
  { text: () => "-5%", act: () => ride.changeIntensity(-5) },
  { text: () => "+5%", act: () => ride.changeIntensity(5) },
  { text: () => "+1 min", act: () => ride.extend() },
  { text: () => "Cadence too low", act: () => toggle("Cadence too low"), isOn: () => ride.status === "Cadence too low" },
  { text: () => "Trainer lost", act: () => toggle("Reconnecting"), isOn: () => ride.status === "Reconnecting" },
  { text: () => "On target", act: () => (ride.onTarget = !ride.onTarget), isOn: () => ride.onTarget },
  {
    text: () => (endAsked ? "Tap again to end" : "End ride"),
    act: () => {
      if (endAsked) ride.set("Ride ended");
      endAsked = !endAsked;
    },
  },
];
const toggle = (status: Status) => ride.set(ride.status === status ? "Riding" : status);
const drawn = buttons.map(({ act }) => {
  const button = document.createElement("button");
  button.addEventListener("click", act);
  find("buttons").append(button);
  return button;
});

const clockText = (ms: number) => `${Math.floor(ms / 60000)}:${String(Math.floor(ms / 1000) % 60).padStart(2, "0")}`;

function showFacts() {
  const pct = ride.clock.percent;
  const facts: [string, string][] = [
    ["State", ride.status],
    ["Step", ride.clock.step ? `${ride.clock.step.role.toLowerCase()}, ${clockText(ride.clock.position.stepDurationMs - ride.clock.position.stepElapsedMs)} left` : "--"],
    ["Workout clock", clockText(ride.clock.position.workoutMs)],
    ["Target", pct === null ? "--" : `${((pct * ride.intensity) / 100).toFixed(0)}% FTP`],
    ["Slope", `${(view.road.place(view.motion.m, { x: 0, y: 0, z: 0, heading: 0, slope: 0, level: 0 }).slope * 100).toFixed(1)}%`],
    ["Intensity", `${ride.intensity}%`],
    ["Distance to the workout", `${Math.abs(ride.m - view.motion.m).toFixed(0)} m`],
    ["Frames per second", performanceText],
    ["Detail left out", `${view.quality.level} of 4`],
  ];
  find("facts").firstElementChild!.replaceChildren(
    ...facts.flatMap(([name, value]) => {
      const [dt, dd] = [document.createElement("dt"), document.createElement("dd")];
      [dt.textContent, dd.textContent] = [name, value];
      return [dt, dd];
    }),
  );
  buttons.forEach(({ text, isOn }, i) => {
    if (drawn[i]!.textContent !== text()) drawn[i]!.textContent = text();
    if (isOn) drawn[i]!.setAttribute("aria-pressed", String(isOn()));
  });
}

/** Draws the whole road from the side: its slope, the start and finish lines, and the vehicle. */
function showProfile() {
  const profile = find<HTMLCanvasElement>("profile");
  const [width, height] = [(profile.width = profile.clientWidth), (profile.height = profile.clientHeight)];
  const draw = profile.getContext("2d")!;
  const route = view.road.route!;
  const x = (m: number) => (m / route.endM) * width;
  const y = (slope: number) => height - ((slope + 3) / 18) * (height - 4) - 2;
  draw.fillStyle = "#7a6a60";
  draw.beginPath();
  draw.moveTo(x(route.slopes[0]!.m), height);
  for (const point of route.slopes) draw.lineTo(x(point.m), y(point.value));
  draw.lineTo(width, height);
  draw.fill();
  const line = (m: number | null, color: string, thick: number) => {
    draw.fillStyle = color;
    if (m !== null) draw.fillRect(Math.min(width - thick, x(m)), 0, thick, height);
  };
  line(route.startM, "#3f8fe2", 3);
  line(route.finishM, "#ffffff", 3);
  line(view.motion.m, "#e2673f", 4);
}

const resize = () => view.resize(innerWidth, innerHeight, Math.min(devicePixelRatio, 1));
addEventListener("resize", resize);
resize();

// Shows a still picture of one moment: ?at=<seconds>&still
const at = Number(asked.get("at") ?? 0);
if (at > 0) {
  ride.set("Riding");
  ride.clock.advance(at * 1000);
  ride.advance(250);
}
if (asked.has("still")) {
  // Nothing is visible until all shaders are compiled. Each call compiles a few.
  while (!view.isPrepared) view.draw(0);
  for (let i = 0; i < 30; i++) view.draw(0.05);
  showFacts();
  showProfile();
  // Screenshots leave out a WebGL canvas, so show a copy of it.
  view.draw(0);
  const copy = document.createElement("canvas");
  [copy.width, copy.height] = [canvas.width, canvas.height];
  copy.getContext("2d")!.drawImage(canvas, 0, 0);
  canvas.replaceWith(copy);
} else {
  let last = performance.now();
  const loop = (now: number) => {
    const speedUp = Number(fast.value);
    ride.advance(Math.min(now - last, 100) * speedUp);
    last = now;
    view.frame(now, speedUp);
    showFacts();
    showProfile();
    requestAnimationFrame(loop);
  };
  requestAnimationFrame(loop);
}
