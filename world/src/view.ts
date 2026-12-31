import * as THREE from "three";
import { Chunk, CHUNK_M, makeShapes, type Shapes } from "./chunk.ts";
import { config } from "./config.ts";
import { Falling } from "./falling.ts";
import { Far } from "./far.ts";
import { boost, gate } from "./gates.ts";
import { GpuClock } from "./gpu.ts";
import type { FromView, Route, ThemeName, TimeOfDay, ToView, Weather } from "./messages.ts";
import type { Models } from "./models.ts";
import { Motion } from "./motion.ts";
import { FARTHEST_M, type Preset, type PresetName, PRESETS, type Toggle } from "./options.ts";
import { Pacer } from "./pacer.ts";
import { Particles } from "./particles.ts";
import { Quality } from "./quality.ts";
import { newPlace, Road } from "./road.ts";
import { Sky } from "./sky.ts";
import { LAMPS, roadIn } from "./surface.ts";
import { noiseTexture, setAnisotropy } from "./textures.ts";
import { Vehicle } from "./vehicle.ts";

const BEHIND_M = 40;
const chunksFor = (viewM: number) => Math.ceil((viewM + BEHIND_M) / CHUNK_M) + 1;
/** The longest time for one step, so a long break is never caught up in one frame. */
const LONGEST_FRAME_S = 0.1;
const REPORT_S = 5;
/** The resolution in each direction, for each level of quality.ts. */
const RESOLUTION = [1, 1, 1, 0.75, 0.55];
/** The lowest number of pixels along the longer side. */
const LEAST_PIXELS = 1000;
/** The most boosts that are visible at the same time. */
const BOOSTS = 6;
/**
 * A layer for the objects that are being prepared. After one of each kind, all geometries follow, this many at once.
 */
const PREPARING = 31;
const SHAPES_AT_ONCE = 10;
const REFLECTED_PIXELS = 128;
/**
 * This many frames may wait for the GPU. Once a frame took longer than this, only one may wait, until enough in a row
 * were quick.
 */
const MOST_WAITING = 3;
const SLOW_CHIP_MS = 150;
const QUICK_IN_A_ROW = 30;
const HIDDEN_BEHIND_M = 60;
/** Just beyond the square of the shadow map, which lies ahead of the vehicle. */
const SHADOWS_TO_M = 74;
/** Tall buildings outside the shadow map can throw shadows into it. */
const TALL_SHADOWS_TO_M = 150;

/**
 * Draws the road it receives. It decides nothing about the workout and only sends ready, error and frame times
 * (VIEW-2).
 */
export class View {
  readonly road = new Road();
  motion = new Motion();
  readonly quality = new Quality();
  private readonly renderer: THREE.WebGLRenderer;
  private readonly scene = new THREE.Scene();
  private readonly camera = new THREE.PerspectiveCamera(58, 1, 0.5, 1000);
  readonly pacer = new Pacer();
  private preset: Preset = PRESETS.high;
  private off: ReadonlySet<Toggle> = new Set();
  private many = chunksFor(PRESETS.high.viewM);
  /**
   * Objects that still have to be drawn once, step by step: one of each kind, then every geometry. Null before the
   * first frame of a world.
   */
  private toPrepare: THREE.Object3D[][] | null = null;
  /** For each frame that the GPU is working on: its fence, and the time it was sent. */
  private readonly waiting: { done: WebGLSync; sinceMs: number }[] = [];
  private quickOnes = 0;
  private readonly gpu: GpuClock;
  private readonly sky: Sky;
  private readonly vehicle: Vehicle;
  private readonly chunks: Chunk[];
  private readonly shapes: Shapes;
  private readonly far: Far;
  private readonly particles = new Particles();
  private readonly falling = new Falling();
  private readonly mirror: THREE.PMREMGenerator;
  private reflected: THREE.WebGLRenderTarget | null = null;
  private readonly start: THREE.Object3D;
  private readonly finish: THREE.Object3D;
  /** The places where intervals start, only in the kart world and only as decoration. */
  private readonly boosts: THREE.Object3D[];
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
  private size = { width: 0, height: 0, most: 1 };
  private readonly last = new THREE.Vector3();
  private foamS = 0;
  private lastMs: number | null = null;
  private frames = 0;
  private framesMs = 0;
  private slowestMs = 0;
  private cpuMs = 0;
  private slowestCpuMs = 0;

  constructor(canvas: HTMLCanvasElement, models: Models, send: (message: FromView) => void) {
    this.send = send;
    this.shapes = makeShapes(models);
    const { air } = this.shapes.around;
    this.vehicle = new Vehicle(models, this.shapes.around);
    this.renderer = new THREE.WebGLRenderer({ canvas, antialias: true });
    canvas.addEventListener("webglcontextlost", () => send({ type: "error", reason: "context_lost" }));
    this.gpu = new GpuClock(this.renderer.getContext() as WebGL2RenderingContext);
    this.renderer.toneMapping = THREE.NeutralToneMapping;
    this.renderer.shadowMap.enabled = true;
    this.start = gate(0x3f8fe2, false, air);
    this.finish = gate(0xf4f1ea, true, air);
    this.boosts = Array.from({ length: BOOSTS }, () => boost(air));
    const waves = noiseTexture();
    this.sky = new Sky(this.scene, waves, air);
    this.sky.setPreset(this.preset);
    this.far = new Far(waves, air);
    this.mirror = new THREE.PMREMGenerator(this.renderer);
    this.chunks = Array.from({ length: chunksFor(FARTHEST_M) }, () => new Chunk(this.shapes));
    this.scene.add(this.vehicle.group, this.far.group, this.particles.group, this.falling.mesh, this.start, this.finish, ...this.boosts, ...this.chunks.map((chunk) => chunk.group));
    this.setWorld("mountain", "midday", "clear");
  }

  /** Sets the limits of the preset, and the parts that were turned off. */
  setOptions(name: PresetName, off: readonly Toggle[]) {
    const preset = PRESETS[name];
    if (preset === this.preset && off.length === this.off.size && off.every((one) => this.off.has(one))) return;
    this.preset = preset;
    this.off = new Set(off);
    this.pacer.isCapped = this.has("cap");
    setAnisotropy(preset.anisotropy);
    this.sky.setPreset(preset);
    this.many = chunksFor(preset.viewM);
    for (const chunk of this.chunks) {
      chunk.index = Number.NaN;
      chunk.group.visible = false;
    }
    const { corners, ground } = this.shapes.around;
    [corners.value, ground.value] = [this.has("ao") ? 1 : 0, this.has("ground") ? 1 : 0];
    this.vehicle.showCue(this.has("cue"));
    this.vehicle.showLights(this.has("lights"));
    this.shown = -1;
    if (this.hasSize) this.applySize();
    // The sky and the light are calculated again.
    const { theme, time, weather } = this;
    this.theme = null;
    if (theme && time && weather) this.setWorld(theme, time, weather);
  }

  private has(one: Toggle) {
    return !this.off.has(one);
  }

  private setWorld(theme: ThemeName, time: TimeOfDay, weather: Weather) {
    if (theme === this.theme && time === this.time && weather === this.weather) return;
    const isOther = theme !== this.theme;
    [this.theme, this.time, this.weather] = [theme, time, weather];
    this.toPrepare = null;
    this.sky.set(theme, time, weather, this.has("skies"), this.has("haze"));
    const { around } = this.shapes;
    around.night.value = this.sky.isDark ? 1 : weather === "clear" ? 0 : weather === "rain" ? 0.5 : 0.3;
    around.brightness.value = this.sky.brightness;
    around.neon.value = theme === "neon" ? 1 : 0;
    around.snow.value = weather === "snow" ? 1 : 0;
    around.wet.value = weather === "rain" ? 1 : 0;
    around.clouds.value = theme === "kart" ? 1 : 0;
    around.mud.value = theme === "forest" ? 1 : 0;
    // Under a gray sky and at night there is less light to block.
    around.shade.value = this.sky.isDark ? 0.42 : weather === "clear" ? 0.55 : 0.5;
    around.sheen.value.copy(this.sky.horizon).lerp(this.sky.top, 0.3);
    around.skyTop.value.copy(this.sky.top);
    around.streaks.value = !this.sky.isDark ? 0 : theme === "neon" ? 1 : theme === "city" ? 0.8 : 0;
    const { road } = this.shapes.ways(theme);
    for (const one of [road, this.shapes.fading.get(road)!]) roadIn(one, around);
    this.falling.set(weather, this.sky.horizon, this.sky.isDark);
    this.far.set(theme, this.sky, this.has("haze"));
    this.particles.set(theme, this.sky.isDark, this.sky.sunColor, weather);
    this.vehicle.setTheme(theme);
    this.vehicle.setLamps(this.sky.isDark);
    this.shapes.foam.color.copy(this.sky.horizon).lerp(new THREE.Color(0xffffff), 0.5).multiplyScalar(0.35 + 0.65 * this.sky.brightness);
    if (isOther) for (const chunk of this.chunks) chunk.index = Number.NaN;
  }

  /** `most` is the number of display pixels for each CSS pixel. */
  resize(width: number, height: number, most: number) {
    this.hasSize = width > 0 && height > 0;
    if (!this.hasSize) return;
    this.size = { width, height, most };
    this.applySize();
    this.camera.aspect = width / height;
    this.camera.updateProjectionMatrix();
  }

  private applySize() {
    const { width, height, most } = this.size;
    const long = Math.max(width, height);
    // This can be lower than the tablet's own resolution (VIEW-14).
    const full = Math.min(most, this.preset.longSide / long);
    this.renderer.setPixelRatio(Math.max(full * RESOLUTION[this.quality.level]!, Math.min(full, LEAST_PIXELS / long)));
    this.renderer.setSize(width, height, false);
  }

  /** Applies the level of detail (VIEW-14). */
  private applyQuality() {
    const { level } = this.quality;
    if (level === this.shown) return;
    const isSharper = this.shown >= 0 && RESOLUTION[level] !== RESOLUTION[this.shown];
    this.shown = level;
    this.falling.thin(level, this.preset.falling);
    this.particles.group.visible = level < 1;
    this.sky.showShadows(this.hasShadows);
    for (const chunk of this.chunks) chunk.showGrass(this.hasGrass);
    if (isSharper) this.applySize();
  }

  private get hasShadows() {
    return this.shown < 2 && this.preset.shadowMap > 0;
  }

  private get hasGrass() {
    return this.shown < 2 && this.preset.hasGrass;
  }

  /**
   * Before the ride, everything is drawn once, also objects that are not visible yet, so that no shader has to be
   * compiled and no texture uploaded during it. That takes a second or two on a tablet, so it is done in small steps,
   * one for each frame: see `hasRoom`. Returns true while there is more to do.
   */
  private prepare(): boolean {
    const isFirst = !this.toPrepare;
    if (!this.toPrepare) {
      // First, the environment map for the paint. It is work for the GPU, so only for a world that is shown.
      this.reflected?.dispose();
      this.reflected = this.mirror.fromScene(this.sky.picture(), 0, 1, 1000, { size: REFLECTED_PIXELS });
      this.vehicle.setSky(this.reflected.texture, this.sky.isDark ? 0.9 : 0.7);
      const kinds = new Map<string, THREE.Object3D>();
      const all: THREE.Object3D[] = [];
      this.scene.traverse((one) => {
        if (!(one instanceof THREE.Mesh || one instanceof THREE.Points || one instanceof THREE.Line) || !one.geometry.getAttribute("position")) return;
        all.push(one);
        const isInstanced = one instanceof THREE.InstancedMesh;
        const materials = [one.material].flat().map((material) => material.uuid).join();
        kinds.set([materials, isInstanced, isInstanced && one.instanceColor !== null, one.receiveShadow, one.castShadow].join(" "), one);
      });
      this.toPrepare = [...kinds.values()].map((one) => [one]);
      while (all.length > 0) this.toPrepare.push(all.splice(0, SHAPES_AT_ONCE));
    }
    if (isFirst) return true;
    const now = this.toPrepare.shift();
    if (!now) return false;
    const hidden: THREE.Object3D[] = [];
    const culled = now.filter((one) => one.frustumCulled);
    // Lights stay unchanged, because their number is part of the shaders.
    const lights: THREE.Object3D[] = [];
    this.scene.traverse((one) => {
      if (one instanceof THREE.Light) lights.push(one);
      else if (!one.visible) hidden.push(one);
    });
    for (const one of hidden) one.visible = true;
    for (const one of culled) one.frustumCulled = false;
    for (const one of [...now, ...lights]) one.layers.enable(PREPARING);
    this.camera.layers.set(PREPARING);
    // Draws a single pixel, or slow devices would take long for an invisible frame.
    this.renderer.setScissor(0, 0, 1, 1);
    this.renderer.setScissorTest(true);
    this.renderer.render(this.scene, this.camera);
    this.renderer.setScissorTest(false);
    this.camera.layers.set(0);
    for (const one of [...now, ...lights]) one.layers.disable(PREPARING);
    for (const one of culled) one.frustumCulled = true;
    for (const one of hidden) one.visible = false;
    return true;
  }

  /**
   * False while the GPU has enough to do. The browser would let frames pile up on a slow one, and the app draws its own
   * screen with the same GPU: it would freeze for seconds, and mistake that for a lost trainer signal.
   */
  private hasRoom(nowMs: number): boolean {
    const gl = this.renderer.getContext() as WebGL2RenderingContext;
    while (this.waiting.length > 0) {
      const { done, sinceMs } = this.waiting[0]!;
      if (gl.getSyncParameter(done, gl.SYNC_STATUS) !== gl.SIGNALED && !gl.isContextLost()) break;
      gl.deleteSync(done);
      this.waiting.shift();
      this.quickOnes = nowMs - sinceMs > SLOW_CHIP_MS ? 0 : this.quickOnes + 1;
    }
    const isOneByOne = this.quickOnes < QUICK_IN_A_ROW || !this.toPrepare || this.toPrepare.length > 0;
    return this.waiting.length < (isOneByOne ? 1 : MOST_WAITING);
  }

  private markSent(nowMs: number) {
    const gl = this.renderer.getContext() as WebGL2RenderingContext;
    const done = gl.fenceSync(gl.SYNC_GPU_COMMANDS_COMPLETE, 0);
    gl.flush();
    if (done) this.waiting.push({ done, sinceMs: nowMs });
  }

  receive(message: ToView) {
    switch (message.type) {
      case "world":
        this.setOptions(message.preset, message.off);
        this.setWorld(message.theme, message.time, message.weather);
        this.quality.warm(message.least);
        break;
      case "route":
        this.setRoute(message.route);
        break;
      case "state":
        this.motion.tell(message.m, message.moving, this.road.route?.speedMps ?? config.speedMps);
        this.onTarget = message.onTarget;
        // A new page shows the effect immediately if the rider is already on target.
        if (!this.hasState && message.onTarget) this.vehicle.glowAtOnce();
        this.hasState = true;
        break;
    }
  }

  private setRoute(route: Route) {
    // Another ride starts at its own position.
    if (this.road.route?.seed !== route.seed) {
      this.motion = new Motion();
      for (const chunk of this.chunks) chunk.index = Number.NaN;
    }
    // Otherwise the land and its plants stay, and only follow the new heights while the road blends.
    this.road.setRoute(route, this.motion.m);
  }

  /** True once all shaders are compiled. Until then, drawing shows nothing. */
  get isPrepared(): boolean {
    return this.toPrepare?.length === 0;
  }

  /** Call this after a break in the background, which doesn't count as a slow frame. */
  rest() {
    this.lastMs = null;
    this.pacer.rest();
    this.quality.rest();
  }

  /** Call this for every refresh of the display. `speedUp` is only for the preview. */
  frame(nowMs: number, speedUp = 1) {
    if (!this.pacer.isDue(nowMs) || !this.hasRoom(nowMs)) return;
    const beganMs = performance.now();
    const tookMs = this.lastMs === null ? 0 : nowMs - this.lastMs;
    this.lastMs = nowMs;
    // Without a frame there is nothing to report. The app treats the silence as a failure and shows the standard
    // screen.
    if (!this.draw(Math.min(tookMs / 1000, LONGEST_FRAME_S), speedUp)) return;
    this.markSent(nowMs);
    this.measure(tookMs, performance.now() - beganMs);
  }

  /** Returns false if there is no road yet, or the GPU is busy. */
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
    this.vehicle.update(seconds, this.motion.speed, this.here.heading, this.onTarget, this.hasShadows);
    this.sky.update(seconds, this.here.heading, this.here.x, this.here.y, this.here.z);
    this.far.update(seconds, this.here.x, this.here.z);
    this.foamS += seconds;
    // Starts again after a while, or the number would get too large for the GPU.
    this.shapes.around.seconds.value = this.foamS % 3600;
    // The waves run up the sand and back.
    this.shapes.foam.map!.offset.set(0.09 * Math.sin(this.foamS * 0.55), 0);
    const [dx, dy, dz] = [this.here.x - this.last.x, this.here.y - this.last.y, this.here.z - this.last.z];
    if (this.particles.group.visible) this.particles.update(seconds, this.motion.speed, dx, dy, dz, this.here.heading);
    this.last.set(this.here.x, this.here.y, this.here.z);

    // Everything is drawn around the vehicle, so numbers stay small on a long ride.
    this.poseVehicle(m);
    this.shapes.around.tide.value = this.here.level;
    if (this.weather === "rain") this.showLamps(m);
    this.far.group.position.y = this.here.level - this.here.y;
    this.putGate(this.start, this.road.startM);
    this.putGate(this.finish, this.road.finishM);
    this.putBoosts(route, seconds);
    const { back, up } = this.vehicle.frame;
    const from = this.smoothAt(m - back);
    this.camera.position.set(from.x - this.here.x, from.y - this.here.y + up, from.z - this.here.z);
    const to = this.smoothAt(m + 16);
    this.camera.lookAt(to.x - this.here.x, to.y - this.here.y - 1, to.z - this.here.z);
    this.sky.group.position.copy(this.camera.position);
    this.falling.update(seconds, dx, dy, dz, this.camera.position, this.here.heading);
    if (this.prepare()) return true;
    this.gpu.begin();
    this.renderer.render(this.scene, this.camera);
    this.gpu.end();
    return true;
  }

  private moveChunks(route: Route, m: number, isBlending: boolean) {
    const first = Math.floor((m - BEHIND_M) / CHUNK_M);
    for (let index = first; index < first + this.many; index++) {
      // Each index always uses the same chunk, so only the one that was passed is filled again.
      const chunk = this.chunks[((index % this.many) + this.many) % this.many]!;
      const [kind, before] = [kindAt(route, index * CHUNK_M), kindAt(route, (index - 1) * CHUNK_M)];
      if (chunk.index !== index || chunk.scenery !== kind) {
        chunk.fill(index, this.road, this.theme!, route.seed, kind, before);
        chunk.showGrass(this.hasGrass);
      } else if (isBlending) {
        chunk.settle(this.road, kind, before, !this.road.isBlending);
      }
      // Objects that rain, snow or fog hide completely are not drawn. The road bends, so the straight distance is a
      // little shorter.
      chunk.group.visible = index * CHUNK_M - m < this.sky.seenM + HIDDEN_BEHIND_M;
      chunk.showSoft(this.has("blobs"), this.sky.isDark && this.has("lights"));
      chunk.fade(index * CHUNK_M - m, this.sky.seenM);
      chunk.castShadows(index * CHUNK_M < m + (this.theme === "city" || this.theme === "neon" ? TALL_SHADOWS_TO_M : SHADOWS_TO_M));
      chunk.group.position.set(chunk.origin.x - this.here.x, chunk.origin.y - this.here.y, chunk.origin.z - this.here.z);
    }
  }

  /**
   * The average of a few places on the road. The road is straight for 4 m at a time, and a camera that follows it
   * exactly would jerk where two parts meet.
   */
  private smoothAt(m: number) {
    const sum = { x: 0, y: 0, z: 0 };
    for (let i = -2; i <= 2; i++) {
      this.road.place(m + i, this.there);
      for (const axis of ["x", "y", "z"] as const) sum[axis] += this.there[axis] / 5;
    }
    return sum;
  }

  /** The vehicle stands on its front and rear wheels. The slope of the road at a single place would change in jumps. */
  private poseVehicle(m: number) {
    const half = Math.max(1.4, this.vehicle.frame.long * 0.36);
    const [front, back] = [this.smoothAt(m + half), this.smoothAt(m - half)];
    const [dx, dy, dz] = [front.x - back.x, front.y - back.y, front.z - back.z];
    this.vehicle.group.position.y = Math.max(0, (front.y + back.y) / 2 - this.here.y);
    this.vehicle.group.rotation.set(Math.atan2(dy, Math.hypot(dx, dz)), -Math.atan2(dx, -dz), 0, "YXZ");
  }

  /** Chooses the lamps that a wet road reflects. */
  private showLamps(m: number) {
    const { lampAt, lampTint, bearing } = this.shapes.around;
    const first = Math.floor((m - BEHIND_M) / CHUNK_M);
    let used = 0;
    for (let index = first; index < first + this.many && used < LAMPS; index++) {
      for (const lamp of this.chunks[((index % this.many) + this.many) % this.many]!.lamps) {
        if (lamp.m < m - this.vehicle.frame.back || used >= LAMPS) continue;
        this.road.place(lamp.m, this.there);
        const { x, y, z, heading } = this.there;
        lampAt.value[used]!.set(x - this.here.x + Math.cos(heading) * lamp.side, y - this.here.y + lamp.up, z - this.here.z + Math.sin(heading) * lamp.side, lamp.up);
        lampTint.value[used++]!.copy(lamp.color);
      }
    }
    for (; used < LAMPS; used++) lampAt.value[used]!.w = 0;
    bearing.value.set(Math.sin(this.here.heading), -Math.cos(this.here.heading), m % CHUNK_M);
  }

  private putGate(gate: THREE.Object3D, m: number | null) {
    gate.visible = m !== null && m > this.motion.m - BEHIND_M && m < this.motion.m + this.preset.viewM;
    if (!gate.visible || m === null) return;
    this.road.place(m, this.there);
    gate.position.set(this.there.x - this.here.x, this.there.y - this.here.y, this.there.z - this.here.z);
    gate.rotation.y = -this.there.heading;
  }

  /**
   * The boosts change nothing: speed and position come only from the workout (VIEW-5). They shrink away while a new
   * road blends in.
   */
  private putBoosts(route: Route, seconds: number) {
    const isShown = this.theme === "kart" && !this.road.isBlending;
    this.boosted = Math.min(1, Math.max(0, this.boosted + (isShown ? 2 : -8) * seconds));
    let used = 0;
    if (this.theme === "kart" && this.boosted > 0) {
      for (const m of route.intervals) {
        if (m < this.motion.m - BEHIND_M || m > this.motion.m + this.preset.viewM || used >= BOOSTS) continue;
        const pad = this.boosts[used++]!;
        this.putGate(pad, m);
        this.road.place(m, this.there);
        pad.rotation.set(Math.atan(this.there.slope), -this.there.heading, 0, "YXZ");
        pad.scale.setScalar(Math.max(0.01, this.boosted));
      }
    }
    for (let i = used; i < BOOSTS; i++) this.boosts[i]!.visible = false;
  }

  private measure(tookMs: number, cpuMs: number) {
    if (tookMs <= 0) return;
    // A new road takes time to build, which says nothing about the level of detail.
    if (this.road.isBlending || !this.toPrepare || this.toPrepare.length > 0) this.quality.rest();
    else this.quality.tell(tookMs, this.pacer.aimMs);
    this.frames++;
    this.framesMs += tookMs;
    this.slowestMs = Math.max(this.slowestMs, tookMs);
    this.cpuMs += cpuMs;
    this.slowestCpuMs = Math.max(this.slowestCpuMs, cpuMs);
    if (this.framesMs < REPORT_S * 1000) return;
    const { width, height } = this.renderer.domElement;
    const { calls, triangles } = this.renderer.info.render;
    const tenths = (value: number) => Math.round(value * 10) / 10;
    this.send({
      type: "performance", fps: Math.round((this.frames * 1000) / this.framesMs), slowestMs: Math.round(this.slowestMs),
      cpuMs: tenths(this.cpuMs / this.frames), slowestCpuMs: Math.round(this.slowestCpuMs), gpuMs: this.gpu.take(),
      level: this.quality.level, width, height, refreshHz: Math.round(1000 / this.pacer.refreshMs), calls, triangles,
    });
    this.frames = this.framesMs = this.slowestMs = this.cpuMs = this.slowestCpuMs = 0;
  }
}

function kindAt(route: Route, m: number) {
  let kind = 0;
  for (const point of route.scenery) if (point.m <= Math.max(0, m)) kind = point.value;
  return kind;
}
