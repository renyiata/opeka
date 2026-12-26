import * as THREE from "three";
import { Chunk, CHUNK_M, makeShapes, type Shapes } from "./chunk.ts";
import { config } from "./config.ts";
import { Falling } from "./falling.ts";
import { Far } from "./far.ts";
import type { FromView, Route, ThemeName, TimeOfDay, ToView, Weather } from "./messages.ts";
import type { Models } from "./models.ts";
import { Motion } from "./motion.ts";
import { Particles } from "./particles.ts";
import { Quality } from "./quality.ts";
import { newPlace, Road } from "./road.ts";
import { Sky } from "./sky.ts";
import { noiseTexture } from "./textures.ts";
import { Vehicle } from "./vehicle.ts";

const BEHIND_M = 40;
const CHUNKS = Math.ceil((config.viewM + BEHIND_M) / CHUNK_M) + 1;
/** Never catch up a long break in one step. */
const LONGEST_FRAME_S = 0.1;
const REPORT_S = 5;
/** Of the pixels in each direction, for each level of quality.ts. */
const RESOLUTION = [1, 1, 1, 0.8, 0.64];
/** More are never in view at once. */
const BOOSTS = 6;
const HIDDEN_BEHIND_M = 40;
/** Shadows further away are hardly seen. */
const SHADOWS_TO_M = 90;

/** Draws the road it is given. It decides nothing about the workout and only sends ready, error and frame times (VIEW-2). */
export class View {
  readonly road = new Road();
  motion = new Motion();
  readonly quality = new Quality();
  private readonly renderer: THREE.WebGLRenderer;
  private readonly scene = new THREE.Scene();
  private readonly camera = new THREE.PerspectiveCamera(58, 1, 0.5, 1000);
  private readonly sky: Sky;
  private readonly vehicle: Vehicle;
  private readonly chunks: Chunk[];
  private readonly shapes: Shapes;
  private readonly far: Far;
  private readonly particles = new Particles();
  private readonly falling = new Falling();
  private readonly mirror: THREE.PMREMGenerator;
  private reflected: THREE.WebGLRenderTarget | null = null;
  private readonly start = gate(0x3f8fe2, false);
  private readonly finish = gate(0xf4f1ea, true);
  /** Where intervals start, only in the kart world and only to look at. */
  private readonly boosts = Array.from({ length: BOOSTS }, () => boost());
  private boosted = 0;
  private readonly send: (message: FromView) => void;
  private readonly here = newPlace();
  private readonly there = newPlace();
  private onTarget = false;
  private hasSize = false;
  private hasState = false;
  private theme: ThemeName | null = null;
  private time: TimeOfDay | null = null;
  private weather: Weather | null = null;
  private shown = -1;
  private size = { width: 0, height: 0, pixelRatio: 1 };
  private readonly last = new THREE.Vector3();
  private foamS = 0;
  private lastMs: number | null = null;
  private frames = 0;
  private framesMs = 0;
  private slowestMs = 0;

  constructor(canvas: HTMLCanvasElement, models: Models, send: (message: FromView) => void) {
    this.send = send;
    this.vehicle = new Vehicle(models);
    this.shapes = makeShapes(models);
    this.renderer = new THREE.WebGLRenderer({ canvas, antialias: true });
    canvas.addEventListener("webglcontextlost", () => send({ type: "error", reason: "context_lost" }));
    this.renderer.toneMapping = THREE.NeutralToneMapping;
    this.renderer.shadowMap.enabled = true;
    const waves = noiseTexture();
    this.sky = new Sky(this.scene, config.viewM, waves);
    this.far = new Far(waves);
    this.mirror = new THREE.PMREMGenerator(this.renderer);
    this.chunks = Array.from({ length: CHUNKS }, () => new Chunk(this.shapes));
    this.scene.add(this.vehicle.group, this.far.group, this.particles.group, this.falling.mesh, this.start, this.finish, ...this.boosts, ...this.chunks.map((chunk) => chunk.group));
    this.setWorld("mountain", "midday", "clear");
  }

  private setWorld(theme: ThemeName, time: TimeOfDay, weather: Weather) {
    if (theme === this.theme && time === this.time && weather === this.weather) return;
    const isOther = theme !== this.theme;
    [this.theme, this.time, this.weather] = [theme, time, weather];
    this.sky.set(theme, time, weather);
    const { around } = this.shapes;
    around.night.value = this.sky.isDark ? 1 : weather === "clear" ? 0 : weather === "rain" ? 0.5 : 0.3;
    around.brightness.value = this.sky.brightness;
    around.neon.value = theme === "neon" ? 1 : 0;
    around.snow.value = weather === "snow" ? 1 : 0;
    around.wet.value = weather === "rain" ? 1 : 0;
    around.sheen.value.copy(this.sky.horizon).lerp(this.sky.top, 0.3);
    around.streaks.value = !this.sky.isDark ? 0 : theme === "neon" ? 1 : theme === "city" ? 0.8 : 0;
    this.falling.set(weather, this.sky.horizon, this.sky.isDark);
    this.far.set(theme, this.sky);
    this.particles.set(theme, this.sky.isDark, this.sky.sunColor, weather);
    this.vehicle.setTheme(theme);
    this.vehicle.setLamps(this.sky.isDark);
    this.reflected?.dispose();
    this.reflected = this.mirror.fromScene(this.sky.picture(), 0, 1, 1000);
    this.vehicle.setSky(this.reflected.texture, this.sky.isDark ? 0.9 : 0.7);
    this.shapes.foam.color.copy(this.sky.horizon).lerp(new THREE.Color(0xffffff), 0.5).multiplyScalar(0.35 + 0.65 * this.sky.brightness);
    if (isOther) for (const chunk of this.chunks) chunk.index = Number.NaN;
  }

  resize(width: number, height: number, pixelRatio: number) {
    this.hasSize = width > 0 && height > 0;
    if (!this.hasSize) return;
    this.size = { width, height, pixelRatio };
    this.applySize();
    this.camera.aspect = width / height;
    this.camera.updateProjectionMatrix();
  }

  private applySize() {
    const { width, height, pixelRatio } = this.size;
    this.renderer.setPixelRatio(pixelRatio * RESOLUTION[this.quality.level]!);
    this.renderer.setSize(width, height, false);
  }

  /** VIEW-14 */
  private applyQuality() {
    const { level } = this.quality;
    if (level === this.shown) return;
    const isSharper = this.shown >= 0 && RESOLUTION[level] !== RESOLUTION[this.shown];
    this.shown = level;
    this.falling.thin(level);
    this.particles.group.visible = level < 1;
    this.sky.showShadows(level < 2);
    for (const chunk of this.chunks) chunk.showGrass(level < 2);
    if (isSharper) this.applySize();
  }

  receive(message: ToView) {
    switch (message.type) {
      case "world":
        this.setWorld(message.theme, message.time, message.weather);
        this.quality.warm(message.least);
        break;
      case "route":
        this.setRoute(message.route);
        break;
      case "state":
        this.motion.tell(message.m, message.moving, this.road.route?.speedMps ?? config.speedMps);
        this.onTarget = message.onTarget;
        // A new page doesn't fade in what was on already.
        if (!this.hasState && message.onTarget) this.vehicle.glowAtOnce();
        this.hasState = true;
        break;
    }
  }

  private setRoute(route: Route) {
    // Another ride starts at its own place.
    if (this.road.route?.seed !== route.seed) {
      this.motion = new Motion();
      for (const chunk of this.chunks) chunk.index = Number.NaN;
    }
    // Else the land and its plants stay, and only follow the new heights while the road blends.
    this.road.setRoute(route, this.motion.m);
  }

  /** After a break in the background, which is not a slow picture. */
  rest() {
    this.lastMs = null;
    this.quality.rest();
  }

  /** Call it for every picture. `speedUp` is only for the preview. */
  frame(nowMs: number, speedUp = 1) {
    const tookMs = this.lastMs === null ? 0 : nowMs - this.lastMs;
    this.lastMs = nowMs;
    // Without a picture there is nothing to report. The app takes the silence for a failure and shows the standard screen.
    if (this.draw(Math.min(tookMs / 1000, LONGEST_FRAME_S), speedUp)) this.measure(tookMs);
  }

  /** False if there is no road yet, or no room to draw it. */
  draw(seconds: number, speedUp = 1): boolean {
    const route = this.road.route;
    if (!route || !this.hasSize) return false;
    const wasBlending = this.road.isBlending;
    this.road.update(seconds);
    // In short steps, or a fast preview would overshoot.
    for (let left = seconds * speedUp; left > 0; left -= 0.1) this.motion.update(Math.min(left, 0.1));
    const m = this.motion.m;
    this.road.place(m, this.here);
    this.applyQuality();
    this.moveChunks(route, m, wasBlending);
    this.vehicle.update(seconds, this.motion.speed, this.here.heading, this.onTarget, this.shown < 2);
    this.sky.update(seconds, this.here.heading);
    this.far.update(seconds, this.here.x, this.here.z);
    this.foamS += seconds;
    // Starts again after a while, or it would get too large for the graphics chip.
    this.shapes.around.seconds.value = this.foamS % 3600;
    // The waves run up the sand and back.
    this.shapes.foam.map!.offset.set(0.09 * Math.sin(this.foamS * 0.55), 0);
    const [dx, dy, dz] = [this.here.x - this.last.x, this.here.y - this.last.y, this.here.z - this.last.z];
    if (this.particles.group.visible) this.particles.update(seconds, this.motion.speed, dx, dy, dz, this.here.heading);
    this.last.set(this.here.x, this.here.y, this.here.z);

    // Everything is drawn around the vehicle, so numbers stay small on a long ride.
    this.vehicle.group.rotation.set(Math.atan(this.here.slope), -this.here.heading, 0, "YXZ");
    this.far.group.position.y = this.here.level - this.here.y;
    this.putGate(this.start, this.road.startM);
    this.putGate(this.finish, this.road.finishM);
    this.putBoosts(route, seconds);
    const { back, up } = this.vehicle.frame;
    this.road.place(m - back, this.there);
    this.camera.position.set(this.there.x - this.here.x, this.there.y - this.here.y + up, this.there.z - this.here.z);
    this.road.place(m + 16, this.there);
    this.camera.lookAt(this.there.x - this.here.x, this.there.y - this.here.y - 1, this.there.z - this.here.z);
    this.sky.group.position.copy(this.camera.position);
    this.falling.update(seconds, dx, dy, dz, this.camera.position, this.here.heading);
    this.renderer.render(this.scene, this.camera);
    return true;
  }

  private moveChunks(route: Route, m: number, isBlending: boolean) {
    const first = Math.floor((m - BEHIND_M) / CHUNK_M);
    for (let index = first; index < first + CHUNKS; index++) {
      // Each index always uses the same chunk, so only the one that was passed is filled again.
      const chunk = this.chunks[((index % CHUNKS) + CHUNKS) % CHUNKS]!;
      const [kind, before] = [kindAt(route, index * CHUNK_M), kindAt(route, (index - 1) * CHUNK_M)];
      if (chunk.index !== index || chunk.scenery !== kind) {
        chunk.fill(index, this.road, this.theme!, route.seed, kind, before);
        chunk.showGrass(this.shown < 2);
      } else if (isBlending) {
        chunk.settle(this.road, kind, before, !this.road.isBlending);
      }
      // What rain, snow or fog hides completely is not drawn. The road bends, so the straight way is a little shorter.
      chunk.group.visible = index * CHUNK_M - m < this.sky.seenM + HIDDEN_BEHIND_M;
      chunk.castShadows(index * CHUNK_M < m + SHADOWS_TO_M);
      chunk.group.position.set(chunk.origin.x - this.here.x, chunk.origin.y - this.here.y, chunk.origin.z - this.here.z);
    }
  }

  private putGate(gate: THREE.Object3D, m: number | null) {
    gate.visible = m !== null && m > this.motion.m - BEHIND_M && m < this.motion.m + config.viewM;
    if (!gate.visible || m === null) return;
    this.road.place(m, this.there);
    gate.position.set(this.there.x - this.here.x, this.there.y - this.here.y, this.there.z - this.here.z);
    gate.rotation.y = -this.there.heading;
  }

  /** They change nothing: speed and place come from the workout alone (VIEW-5). They shrink away while a new road blends in. */
  private putBoosts(route: Route, seconds: number) {
    const isShown = this.theme === "kart" && !this.road.isBlending;
    this.boosted = Math.min(1, Math.max(0, this.boosted + (isShown ? 2 : -8) * seconds));
    let used = 0;
    if (this.theme === "kart" && this.boosted > 0) {
      for (const m of route.intervals) {
        if (m < this.motion.m - BEHIND_M || m > this.motion.m + config.viewM || used >= BOOSTS) continue;
        const pad = this.boosts[used++]!;
        this.putGate(pad, m);
        this.road.place(m, this.there);
        pad.rotation.set(Math.atan(this.there.slope), -this.there.heading, 0, "YXZ");
        pad.scale.setScalar(Math.max(0.01, this.boosted));
      }
    }
    for (let i = used; i < BOOSTS; i++) this.boosts[i]!.visible = false;
  }

  private measure(tookMs: number) {
    if (tookMs <= 0) return;
    // A new road costs time by itself. That says nothing about the detail.
    if (this.road.isBlending) this.quality.rest();
    else this.quality.tell(tookMs);
    this.frames++;
    this.framesMs += tookMs;
    this.slowestMs = Math.max(this.slowestMs, tookMs);
    if (this.framesMs < REPORT_S * 1000) return;
    this.send({ type: "performance", fps: Math.round((this.frames * 1000) / this.framesMs), slowestMs: Math.round(this.slowestMs) });
    this.frames = this.framesMs = this.slowestMs = 0;
  }
}

function kindAt(route: Route, m: number) {
  let kind = 0;
  for (const point of route.scenery) if (point.m <= Math.max(0, m)) kind = point.value;
  return kind;
}

/** Three bright arrows on the track. */
function boost() {
  const group = new THREE.Group();
  const [plate, arrow] = [new THREE.MeshLambertMaterial({ color: 0x3a3560 }), new THREE.MeshBasicMaterial({ color: 0xffc62e })];
  const base = new THREE.Mesh(new THREE.BoxGeometry(4.4, 0.05, 6.4), plate);
  base.position.y = 0.05;
  group.add(base);
  for (let i = 0; i < 3; i++) {
    for (const side of [-1, 1]) {
      const half = new THREE.Mesh(new THREE.BoxGeometry(2.1, 0.03, 0.55), arrow);
      half.position.set(side * 0.78, 0.09, 1.9 - i * 1.9);
      half.rotation.y = side * -0.7;
      group.add(half);
    }
  }
  return group;
}

/** Two posts with a banner over the road and a line across it. Checkered for the finish (VIEW-7). */
function gate(color: number, checkered: boolean) {
  const group = new THREE.Group();
  const plain = new THREE.MeshLambertMaterial({ color, emissive: color, emissiveIntensity: 0.25 });
  const dark = new THREE.MeshLambertMaterial({ color: 0x17171a });
  const add = (size: [number, number, number], at: [number, number, number], material: THREE.Material) => {
    const mesh = new THREE.Mesh(new THREE.BoxGeometry(...size), material);
    mesh.position.set(...at);
    group.add(mesh);
  };
  for (const side of [-5.2, 5.2]) add([0.3, 6.4, 0.3], [side, 3.2, 0], plain);
  const [columns, rows] = checkered ? [16, 2] : [1, 1];
  for (let x = 0; x < columns; x++) {
    for (let y = 0; y < rows; y++) {
      const material = (x + y) % 2 === 0 ? plain : dark;
      const width = 10.4 / columns;
      add([width, 1.3 / rows, 0.2], [-5.2 + (x + 0.5) * width, 5.4 + (y + 0.5) * (1.3 / rows), 0], material);
      if (Math.abs(-5.2 + (x + 0.5) * width) < 4 || !checkered) add([Math.min(width, 8), 0.03, 0.9 / rows], [checkered ? -5.2 + (x + 0.5) * width : 0, 0.04, (y - (rows - 1) / 2) * (0.9 / rows)], material);
    }
  }
  return group;
}
