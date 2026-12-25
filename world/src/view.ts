import * as THREE from "three";
import { Chunk, CHUNK_M, makeShapes } from "./chunk.ts";
import { config } from "./config.ts";
import type { FromView, Route, ToView } from "./messages.ts";
import { Motion } from "./motion.ts";
import { newPlace, Road } from "./road.ts";
import { Sky } from "./sky.ts";
import { Vehicle } from "./vehicle.ts";

const BEHIND_M = 40;
const CHUNKS = Math.ceil((config.viewM + BEHIND_M) / CHUNK_M) + 1;
/** Never catch up a long break in one step. */
const LONGEST_FRAME_S = 0.1;
const REPORT_S = 5;

/** Draws the road it is given. It decides nothing about the workout and only sends ready, error and frame times (VIEW-2). */
export class View {
  readonly road = new Road();
  motion = new Motion();
  private readonly renderer: THREE.WebGLRenderer;
  private readonly scene = new THREE.Scene();
  private readonly camera = new THREE.PerspectiveCamera(58, 1, 0.5, 1000);
  private readonly sky: Sky;
  private readonly vehicle = new Vehicle();
  private readonly chunks: Chunk[];
  private readonly land: THREE.Mesh<THREE.CircleGeometry, THREE.MeshLambertMaterial>;
  private readonly start = gate(0x3f8fe2, false);
  private readonly finish = gate(0xf4f1ea, true);
  private readonly send: (message: FromView) => void;
  private readonly here = newPlace();
  private readonly there = newPlace();
  private onTarget = false;
  private hasSize = false;
  private lastMs: number | null = null;
  private frames = 0;
  private framesMs = 0;
  private slowestMs = 0;

  constructor(canvas: HTMLCanvasElement, send: (message: FromView) => void) {
    this.send = send;
    this.renderer = new THREE.WebGLRenderer({ canvas, antialias: true });
    canvas.addEventListener("webglcontextlost", () => send({ type: "error", reason: "context_lost" }));
    this.sky = new Sky(this.scene, config.viewM);
    const shapes = makeShapes();
    this.chunks = Array.from({ length: CHUNKS }, () => new Chunk(shapes));
    this.land = new THREE.Mesh(new THREE.CircleGeometry(880, 48).rotateX(-Math.PI / 2), new THREE.MeshLambertMaterial({ color: 0x4f7f96 }));
    this.scene.add(this.vehicle.group, this.land, this.start, this.finish, ...this.chunks.map((chunk) => chunk.group));
    this.sky.set("midday");
  }

  resize(width: number, height: number, pixelRatio: number) {
    this.hasSize = width > 0 && height > 0;
    if (!this.hasSize) return;
    this.renderer.setPixelRatio(pixelRatio);
    this.renderer.setSize(width, height, false);
    this.camera.aspect = width / height;
    this.camera.updateProjectionMatrix();
  }

  receive(message: ToView) {
    switch (message.type) {
      case "world":
        this.sky.set(message.time);
        this.vehicle.setLamps(this.sky.isDark);
        break;
      case "route":
        this.setRoute(message.route);
        break;
      case "state":
        this.motion.tell(message.m, message.moving, this.road.route?.speedMps ?? config.speedMps);
        this.onTarget = message.onTarget;
        break;
    }
  }

  private setRoute(route: Route) {
    // Another ride starts at its own place.
    if (this.road.route?.seed !== route.seed) this.motion = new Motion();
    this.road.setRoute(route, this.motion.m);
    for (const chunk of this.chunks) chunk.index = Number.NaN;
  }

  /** After a break in the background, which is not a slow picture. */
  rest() {
    this.lastMs = null;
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
    this.vehicle.update(seconds, this.motion.speed, this.onTarget);
    const m = this.motion.m;
    this.road.place(m, this.here);
    this.moveChunks(route, m, wasBlending);

    // Everything is drawn around the vehicle, so numbers stay small on a long ride.
    this.vehicle.group.rotation.set(Math.atan(this.here.slope), -this.here.heading, 0, "YXZ");
    this.land.position.y = this.here.level - this.here.y;
    this.putGate(this.start, this.road.startM);
    this.putGate(this.finish, this.road.finishM);
    this.road.place(m - 11, this.there);
    this.camera.position.set(this.there.x - this.here.x, this.there.y - this.here.y + 4.4, this.there.z - this.here.z);
    this.road.place(m + 16, this.there);
    this.camera.lookAt(this.there.x - this.here.x, this.there.y - this.here.y - 1, this.there.z - this.here.z);
    this.sky.group.position.copy(this.camera.position);
    this.renderer.render(this.scene, this.camera);
    return true;
  }

  private moveChunks(route: Route, m: number, isBlending: boolean) {
    const first = Math.floor((m - BEHIND_M) / CHUNK_M);
    for (let index = first; index < first + CHUNKS; index++) {
      // Each index always uses the same chunk, so only the one that was passed is filled again.
      const chunk = this.chunks[((index % CHUNKS) + CHUNKS) % CHUNKS]!;
      if (isBlending || chunk.index !== index) {
        chunk.fill(index, this.road, route.seed, kindAt(route, index * CHUNK_M), kindAt(route, (index - 1) * CHUNK_M));
      }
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

  private measure(tookMs: number) {
    if (tookMs <= 0) return;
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
