import * as THREE from "three";
import { mergeGeometries } from "three/examples/jsm/utils/BufferGeometryUtils.js";
import { inAir } from "./air.ts";
import { config } from "./config.ts";
import { Cue, CUES, hasFlames } from "./cue.ts";
import type { ThemeName } from "./messages.ts";
import type { Models } from "./models.ts";
import { Soft, softMaterial, SQUARE } from "./soft.ts";
import { newSurroundings } from "./surface.ts";

/**
 * A cross-section of a body: its position along the length, its half width, and its lowest and highest point. A smaller
 * `square` makes it rounder.
 */
interface Slice {
  z: number;
  half: number;
  from: number;
  to: number;
  square?: number;
}

const AROUND = 28;

/** A smooth surface over cross-sections, closed at both ends. */
function skin(slices: Slice[]) {
  const corners: number[] = [];
  const index: number[] = [];
  for (const { z, half, from, to, square = 4.5 } of slices) {
    for (let i = 0; i < AROUND; i++) {
      const angle = (i / AROUND) * 2 * Math.PI;
      const round = (value: number) => Math.sign(value) * Math.abs(value) ** (2 / square);
      corners.push(round(Math.cos(angle)) * half, (from + to) / 2 + (round(Math.sin(angle)) * (to - from)) / 2, z);
    }
  }
  for (let slice = 0; slice < slices.length - 1; slice++) {
    for (let i = 0; i < AROUND; i++) {
      const [a, b] = [slice * AROUND + i, slice * AROUND + ((i + 1) % AROUND)];
      index.push(a, a + AROUND, b, b, a + AROUND, b + AROUND);
    }
  }
  for (const [slice, isBack] of [[0, false], [slices.length - 1, true]] as const) {
    const { from, to, z } = slices[slice]!;
    const middle = corners.length / 3;
    corners.push(0, (from + to) / 2, z);
    for (let i = 0; i < AROUND; i++) {
      const [a, b] = [slice * AROUND + i, slice * AROUND + ((i + 1) % AROUND)];
      index.push(middle, ...(isBack ? [a, b] : [b, a]));
    }
  }
  const shape = new THREE.BufferGeometry().setAttribute("position", new THREE.Float32BufferAttribute(corners, 3)).setIndex(index);
  shape.computeVertexNormals();
  return shape;
}

const box = (w: number, h: number, d: number, x: number, y: number, z: number, tilt = 0) => new THREE.BoxGeometry(w, h, d).rotateX(tilt).translate(x, y, z);
const pair = (make: (side: number) => THREE.BufferGeometry) => [make(-1), make(1)];
/** Merges shapes with the same material into one mesh. */
const one = (...shapes: THREE.BufferGeometry[]) => mergeGeometries(shapes.map((shape) => {
  const flat = shape.index ? shape.toNonIndexed() : shape;
  flat.deleteAttribute("uv");
  return flat;
}))!;

/** The parts of a car. The front is at -z. */
interface Car {
  paint: number;
  body: THREE.BufferGeometry;
  glass: THREE.BufferGeometry;
  /** Bumpers, sills, grilles. */
  dark: THREE.BufferGeometry;
  /** Stripes and numbers. */
  trim: THREE.BufferGeometry;
  trimColor: number;
  rear: THREE.BufferGeometry;
  front: THREE.BufferGeometry;
  wheels: { x: number; front: number; back: number; radius: number; wide: number; rim: number };
}

function rallyCar(): Car {
  const wheels = { x: 0.84, front: -1.32, back: 1.26, radius: 0.36, wide: 0.27, rim: 0xf0ece0 };
  return {
    paint: 0x1f6fd0,
    body: one(
      skin([
        { z: -2.08, half: 0.7, from: 0.38, to: 0.7 }, { z: -1.98, half: 0.84, from: 0.3, to: 0.82 }, { z: -1.4, half: 0.93, from: 0.27, to: 0.94 },
        { z: -0.75, half: 0.95, from: 0.26, to: 1.02 }, { z: 0.9, half: 0.95, from: 0.26, to: 1.05 }, { z: 1.55, half: 0.93, from: 0.28, to: 1.04 },
        { z: 1.88, half: 0.87, from: 0.36, to: 0.98 }, { z: 1.96, half: 0.76, from: 0.45, to: 0.88 },
      ]),
      // The roof, its scoop and the big rear wing of a rally car.
      skin([{ z: -0.42, half: 0.56, from: 1.44, to: 1.5 }, { z: -0.2, half: 0.62, from: 1.4, to: 1.56 }, { z: 0.95, half: 0.61, from: 1.4, to: 1.56 }, { z: 1.32, half: 0.57, from: 1.4, to: 1.5 }]),
      box(0.34, 0.1, 0.36, 0, 1.59, -0.02),
      box(1.36, 0.05, 0.34, 0, 1.62, 1.5, -0.12), ...pair((side) => box(0.05, 0.2, 0.36, side * 0.68, 1.58, 1.5)),
      ...pair((side) => box(0.14, 0.12, 0.2, side * 1.03, 1.12, -0.62)),
    ),
    glass: skin([{ z: -1, half: 0.7, from: 0.95, to: 1.02 }, { z: -0.42, half: 0.7, from: 0.95, to: 1.47 }, { z: 1.2, half: 0.69, from: 0.95, to: 1.48 }, { z: 1.68, half: 0.72, from: 0.95, to: 1.08 }]),
    dark: one(
      box(1.6, 0.16, 0.14, 0, 0.36, 1.93), box(1.5, 0.16, 0.14, 0, 0.36, -2.04), box(0.9, 0.12, 0.05, 0, 0.62, -2.09),
      ...pair((side) => box(0.08, 0.14, 2, side * 0.93, 0.3, 0)),
      ...pair((side) => box(0.26, 0.24, 0.03, side * wheels.x, 0.25, 1.72)),
      ...pair((side) => new THREE.CylinderGeometry(0.06, 0.06, 0.16, 10).rotateX(Math.PI / 2).translate(side * 0.5, 0.36, 1.99)),
      box(0.03, 0.42, 0.03, -0.3, 1.78, 0.9, 0.3),
    ),
    trim: one(
      box(0.24, 0.012, 1.2, -0.2, 1.575, 0.38), box(0.24, 0.012, 1.2, 0.2, 1.575, 0.38),
      ...pair((side) => box(0.02, 0.1, 2.6, side * 0.955, 0.78, 0.1)), box(0.5, 0.13, 0.02, 0, 0.62, 1.97),
    ),
    trimColor: 0xffd23c,
    rear: one(...pair((side) => box(0.16, 0.3, 0.06, side * 0.72, 0.8, 1.91))),
    front: one(...pair((side) => box(0.34, 0.15, 0.08, side * 0.58, 0.7, -2.03))),
    wheels,
  };
}

function sportsCar(): Car {
  const wheels = { x: 0.88, front: -1.42, back: 1.28, radius: 0.36, wide: 0.32, rim: 0xd8dbe0 };
  return {
    paint: 0xd8262e,
    body: one(
      skin([
        { z: -2.28, half: 0.66, from: 0.3, to: 0.48 }, { z: -2.12, half: 0.86, from: 0.24, to: 0.6 }, { z: -1.4, half: 0.98, from: 0.2, to: 0.8 },
        { z: -0.6, half: 0.95, from: 0.2, to: 0.84 }, { z: 0.5, half: 0.95, from: 0.2, to: 0.88 }, { z: 1.25, half: 1.02, from: 0.2, to: 0.96 },
        { z: 1.85, half: 0.98, from: 0.28, to: 0.93 }, { z: 2.1, half: 0.88, from: 0.38, to: 0.84 },
      ]),
      skin([{ z: -0.16, half: 0.5, from: 1.12, to: 1.17 }, { z: 0.05, half: 0.56, from: 1.08, to: 1.21 }, { z: 0.6, half: 0.55, from: 1.08, to: 1.21 }, { z: 0.95, half: 0.5, from: 1.06, to: 1.14 }]),
      box(1.66, 0.04, 0.3, 0, 1.13, 1.94, -0.1), ...pair((side) => box(0.05, 0.22, 0.2, side * 0.62, 1.02, 1.94)),
      ...pair((side) => box(0.16, 0.1, 0.18, side * 1.03, 0.93, -0.5)),
    ),
    glass: skin([{ z: -0.95, half: 0.68, from: 0.74, to: 0.84 }, { z: -0.16, half: 0.63, from: 0.74, to: 1.14 }, { z: 0.85, half: 0.61, from: 0.74, to: 1.14 }, { z: 1.62, half: 0.62, from: 0.74, to: 0.96 }]),
    dark: one(
      box(1.62, 0.2, 0.12, 0, 0.36, 2.06), box(1.4, 0.12, 0.1, 0, 0.3, -2.24), ...pair((side) => box(0.06, 0.12, 2, side * 0.97, 0.24, -0.05)),
      ...[-0.5, -0.36, 0.36, 0.5].map((x) => new THREE.CylinderGeometry(0.055, 0.055, 0.14, 10).rotateX(Math.PI / 2).translate(x, 0.36, 2.12)),
      ...[0, 1, 2].map((i) => box(1, 0.02, 0.07, 0, 0.99 - 0.015 * i, 1.3 + 0.14 * i)),
      ...pair((side) => box(0.05, 0.2, 0.5, side * 0.985, 0.6, 0.72)),
    ),
    trim: one(...pair((side) => box(0.02, 0.05, 2.2, side * 0.968, 0.42, -0.1))),
    trimColor: 0xf4f1ea,
    rear: one(box(1.44, 0.07, 0.05, 0, 0.72, 2.07), ...pair((side) => box(0.3, 0.1, 0.06, side * 0.58, 0.72, 2.06))),
    front: one(...pair((side) => box(0.4, 0.08, 0.1, side * 0.6, 0.56, -2.14))),
    wheels,
  };
}

/** A round bar from one place to another. */
function bar(a: readonly [number, number, number], b: readonly [number, number, number], thick = 0.035) {
  const [from, to] = [new THREE.Vector3(...a), new THREE.Vector3(...b)];
  const way = to.clone().sub(from);
  return new THREE.CylinderGeometry(thick, thick, way.length(), 7)
    .applyQuaternion(new THREE.Quaternion().setFromUnitVectors(new THREE.Vector3(0, 1, 0), way.normalize())).translate(...from.add(to).multiplyScalar(0.5).toArray());
}

/** For the forest: a cage of bars, high wheels and a spare one at the back. */
function buggy(): Car {
  const wheels = { x: 0.98, front: -1.3, back: 1.2, radius: 0.47, wide: 0.36, rim: 0xe8e2d2 };
  const cage = pair((side) => one(
    bar([side * 0.62, 0.9, -0.85], [side * 0.55, 1.72, -0.3]), bar([side * 0.55, 1.72, -0.3], [side * 0.55, 1.76, 0.62]), bar([side * 0.55, 1.76, 0.62], [side * 0.66, 0.92, 1.45]),
    bar([side * 0.62, 0.86, 0.62], [side * 0.55, 1.76, 0.62]), bar([side * 0.74, 0.72, -0.8], [side * 0.74, 0.72, 0.9], 0.045),
  ));
  return {
    paint: 0xf08a1c,
    body: one(
      skin([
        { z: -1.95, half: 0.36, from: 0.62, to: 0.8 }, { z: -1.75, half: 0.48, from: 0.52, to: 0.94 }, { z: -0.95, half: 0.62, from: 0.46, to: 1.06 },
        { z: -0.6, half: 0.66, from: 0.44, to: 0.86 }, { z: 0.9, half: 0.66, from: 0.44, to: 0.86 }, { z: 1.35, half: 0.6, from: 0.5, to: 1.02 }, { z: 1.6, half: 0.5, from: 0.56, to: 0.96 },
      ]),
      ...cage, ...[[-0.3, 1.72], [0.62, 1.76], [0.16, 1.75]].map(([z, y]) => bar([-0.55, y!, z!], [0.55, y!, z!])), bar([-0.66, 0.92, 1.45], [0.66, 0.92, 1.45]),
      ...pair((side) => one(box(0.42, 0.05, 0.86, side * 0.98, 1.0, -1.32), box(0.42, 0.05, 0.86, side * 0.98, 1.0, 1.2))),
    ),
    glass: box(1.06, 0.03, 0.8, 0, 1.79, 0.16),
    dark: one(
      ...pair((side) => box(0.42, 0.62, 0.2, side * 0.3, 1.12, 0.46, -0.15)), ...pair((side) => box(0.42, 0.16, 0.5, side * 0.3, 0.86, 0.18)),
      box(1.1, 0.12, 0.1, 0, 0.6, -2), box(1.1, 0.12, 0.1, 0, 0.62, 1.68), box(0.8, 0.34, 0.4, 0, 0.78, 1.5),
      ...pair((side) => one(bar([side * 0.45, 0.6, -1.3], [side * 0.95, 0.48, -1.3], 0.05), bar([side * 0.45, 0.6, 1.2], [side * 0.95, 0.48, 1.2], 0.05), bar([side * 0.34, 0.9, 1.6], [side * 0.34, 1.0, 1.92], 0.05))),
      new THREE.TorusGeometry(0.31, 0.13, 8, 20).translate(0, 1.22, 1.62),
    ),
    trim: one(box(0.16, 0.012, 0.85, 0, 1.01, -1.35, 0.13), new THREE.CylinderGeometry(0.16, 0.16, 0.06, 12).rotateX(Math.PI / 2).translate(0, 1.22, 1.66)),
    trimColor: 0xf4f1ea,
    rear: one(...pair((side) => box(0.12, 0.12, 0.06, side * 0.44, 0.84, 1.62))),
    front: one(...pair((side) => new THREE.CylinderGeometry(0.12, 0.12, 0.08, 12).rotateX(Math.PI / 2).translate(side * 0.34, 0.9, -1.84)), ...[-0.36, -0.12, 0.12, 0.36].map((x) => box(0.16, 0.1, 0.07, x, 1.86, -0.32))),
    wheels,
  };
}

/** For the platformer: an egg-shaped wind-up toy with large wheels and a key in its back. */
function windUp(): Car {
  const wheels = { x: 0.8, front: -0.88, back: 0.86, radius: 0.46, wide: 0.34, rim: 0xffd23c };
  const key = pair((side) => new THREE.TorusGeometry(0.2, 0.06, 7, 16).scale(1, 1.2, 1).rotateZ(0.2 * side).translate(side * 0.24, 0.98, 1.74));
  return {
    paint: 0x17a398,
    body: one(
      skin([
        { z: -1.42, half: 0.2, from: 0.68, to: 0.92, square: 2.2 }, { z: -1.3, half: 0.46, from: 0.5, to: 1.12, square: 2.2 }, { z: -0.95, half: 0.72, from: 0.36, to: 1.3, square: 2.3 },
        { z: -0.4, half: 0.86, from: 0.3, to: 1.4, square: 2.4 }, { z: 0.3, half: 0.88, from: 0.3, to: 1.42, square: 2.4 }, { z: 0.9, half: 0.76, from: 0.36, to: 1.34, square: 2.3 },
        { z: 1.24, half: 0.5, from: 0.5, to: 1.18, square: 2.2 }, { z: 1.36, half: 0.22, from: 0.68, to: 0.98, square: 2.2 },
      ]),
      ...pair((side) => one(...[wheels.front, wheels.back].map((z) => new THREE.TorusGeometry(0.52, 0.09, 7, 18, Math.PI).rotateY(Math.PI / 2).translate(side * 0.82, 0.5, z)))),
    ),
    glass: skin([
      { z: -0.86, half: 0.04, from: 1.12, to: 1.2, square: 2.1 }, { z: -0.72, half: 0.36, from: 1.05, to: 1.42, square: 2.1 }, { z: -0.5, half: 0.56, from: 1.0, to: 1.72, square: 2.1 }, { z: 0, half: 0.66, from: 1.0, to: 1.95, square: 2.1 },
      { z: 0.5, half: 0.56, from: 1.0, to: 1.78, square: 2.1 }, { z: 0.74, half: 0.36, from: 1.05, to: 1.5, square: 2.1 }, { z: 0.88, half: 0.04, from: 1.12, to: 1.2, square: 2.1 },
    ]),
    dark: one(box(1.2, 0.14, 0.12, 0, 0.42, 1.3), box(1.2, 0.14, 0.12, 0, 0.42, -1.34)),
    trim: one(...key, new THREE.CylinderGeometry(0.06, 0.06, 0.5, 8).rotateX(Math.PI / 2).translate(0, 1.0, 1.52), ...pair((side) => box(0.03, 0.12, 1.5, side * 0.87, 0.86, 0)), new THREE.SphereGeometry(0.1, 10, 8).translate(0, 2.42, 0.2), bar([0, 1.9, 0.2], [0, 2.36, 0.2], 0.02)),
    trimColor: 0xffd23c,
    rear: one(...pair((side) => new THREE.SphereGeometry(0.11, 10, 8).translate(side * 0.46, 0.84, 1.24))),
    front: one(...pair((side) => new THREE.SphereGeometry(0.16, 12, 8).translate(side * 0.44, 0.86, -1.16))),
    wheels,
  };
}

/** The position of the camera, and the size of the vehicle for the light under and behind it. */
export interface Frame {
  back: number;
  up: number;
  half: number;
  long: number;
}
const SMALL_CAR: Frame = { back: 11, up: 4.4, half: 0.72, long: 4.5 };
type Look = { make: () => Car; frame: Frame } | { model: string; rear: THREE.BufferGeometry; front: THREE.BufferGeometry; frame: Frame };
const lights = (x: number, y: number, z: number, wide: number, tall: number) => one(...pair((side) => box(wide, tall, 0.06, side * x, y, z)));

const LOOKS: Record<ThemeName, () => Look> = {
  mountain: () => ({ make: rallyCar, frame: SMALL_CAR }),
  coast: () => ({ make: sportsCar, frame: SMALL_CAR }),
  forest: () => ({ make: buggy, frame: { ...SMALL_CAR, half: 0.98 } }),
  platformer: () => ({ make: windUp, frame: { back: 10, up: 4.2, half: 0.8, long: 3.2 } }),
  kart: () => ({ model: "kart", rear: lights(0.3, 0.42, 1.42, 0.22, 0.08), front: lights(0.5, 0.36, -1.46, 0.2, 0.08), frame: { back: 9.5, up: 3.9, half: 0.76, long: 3.2 } }),
  neon: () => ({ model: "future", rear: one(box(1.5, 0.07, 0.06, 0, 0.72, 2.36)), front: lights(0.62, 0.46, -2.34, 0.4, 0.06), frame: { ...SMALL_CAR, half: 0.82, long: 4.9 } }),
  city: () => ({ model: "tram", rear: lights(1.05, 1.1, 4.0, 0.26, 0.2), front: lights(1.05, 1.1, -4.0, 0.3, 0.2), frame: { back: 18.5, up: 10, half: 1.3, long: 8.4 } }),
  plains: () => ({ model: "pickup", rear: lights(0.94, 0.98, 2.44, 0.2, 0.3), front: lights(0.86, 0.95, -2.44, 0.3, 0.2), frame: { ...SMALL_CAR, half: 0.9, long: 5 } }),
};

/**
 * The car of a theme. The particles behind it (cue.ts) are the only sign of effort, and there is no sign for missing
 * the target (VIEW-10).
 */
export class Vehicle {
  readonly group = new THREE.Group();
  /** The part that rolls and pitches. The wheels stay on the road. */
  private readonly body = new THREE.Group();
  private wheels: THREE.Object3D[] = [];
  private readonly glow: THREE.MeshBasicMaterial;
  private readonly lamps = new THREE.SpotLight(0xfff0d0, 0, 120, 0.56, 0.7, 0.9);
  private readonly rearLight = new THREE.MeshBasicMaterial({ color: 0xc01810 });
  private readonly frontLight = new THREE.MeshBasicMaterial({ color: 0xfff6dc });
  private readonly paint = new THREE.MeshStandardMaterial({ roughness: 0.3, metalness: 0.25 });
  private readonly glass = new THREE.MeshStandardMaterial({ color: 0x12161c, roughness: 0.08, metalness: 0.7 });
  private readonly dark = new THREE.MeshStandardMaterial({ color: 0x1b1c1f, roughness: 0.75 });
  private readonly trim = new THREE.MeshStandardMaterial({ roughness: 0.45 });
  private readonly rim = new THREE.MeshStandardMaterial({ roughness: 0.35, metalness: 0.6 });
  /** The material for the models of the packs, which have vertex colors. */
  private readonly painted = new THREE.MeshStandardMaterial({ vertexColors: true, roughness: 0.38, metalness: 0.12 });
  /** The contact shadow under the vehicle, and the light around its rear lamps. */
  private readonly soft: Soft;
  private readonly softness = { shade: { value: 0.4 }, shine: { value: 0 } };
  private isLit = false;
  private hasLights = true;
  private hasCue = true;
  private readonly cue = new Cue();
  private readonly halo: THREE.Mesh;
  private readonly models: Models;
  private radii: number[] = [];
  frame = SMALL_CAR;
  private theme: ThemeName | null = null;
  private glowing = 0;
  private lastSpeed = 0;
  private lastHeading: number | null = null;
  private nod = 0;
  private flames = false;
  private roll = 0;
  private seconds = 0;

  constructor(models: Models, around = newSurroundings()) {
    this.models = models;
    this.soft = new Soft(softMaterial(around.air, this.softness), 3);
    for (const material of [this.rearLight, this.frontLight, this.paint, this.glass, this.dark, this.trim, this.rim, this.painted]) inAir(material, around.air);

    this.glow = new THREE.MeshBasicMaterial({ transparent: true, opacity: 0, vertexColors: true, depthWrite: false, fog: false });
    const halo = new THREE.Mesh(new THREE.CircleGeometry(1.5, 24).rotateX(-Math.PI / 2), this.glow);
    const fade = new Float32Array(halo.geometry.getAttribute("position").count * 4).fill(1);
    for (let i = 0; i < fade.length; i += 4) fade[i + 3] = i === 0 ? 0.45 : 0;
    halo.geometry.setAttribute("color", new THREE.BufferAttribute(fade, 4));
    halo.position.y = 0.08;
    this.halo = halo;

    this.lamps.position.set(0, 1.2, -1.8);
    this.lamps.target.position.set(0, -0.5, -25);
    this.soft.mesh.renderOrder = 0;
    this.group.add(this.soft.mesh, halo, this.cue.mesh, this.lamps, this.lamps.target, this.body);
  }

  setTheme(theme: ThemeName) {
    if (this.theme === theme) return;
    this.theme = theme;
    for (const old of [this.body, ...this.wheels]) {
      old.traverse((child) => { if (child instanceof THREE.Mesh) (child.geometry as THREE.BufferGeometry).dispose(); });
    }
    if (this.wheels.length > 0) this.group.remove(...this.wheels);
    this.body.clear();
    const look = LOOKS[theme]();
    this.frame = look.frame;
    const { half, long } = this.frame;
    this.halo.scale.set(half * 1.67, 1, long * 0.44);
    this.cue.setTheme(theme);
    this.flames = hasFlames(theme);
    this.cue.mesh.rotation.set(0, 0, 0);
    this.cue.mesh.position.set(0, 0, 0);
    this.glow.color.setHex(CUES[theme].glow);
    this.soft.begin();
    const [x, z] = [half + 0.5, long / 2 + 0.35];
    this.soft.flat(SQUARE!, [-x, 0.03, -z, x, 0.03, -z, -x, 0.03, z, x, 0.03, z], [-1, 1, -1, 1], 1, 0, 0);
    const parts: [THREE.BufferGeometry, THREE.Material][] = [];
    if ("make" in look) {
      const car = look.make();
      this.paint.color.setHex(car.paint);
      this.trim.color.setHex(car.trimColor);
      this.rim.color.setHex(car.wheels.rim);
      parts.push([car.body, this.paint], [car.glass, this.glass], [car.dark, this.dark], [car.trim, this.trim], [car.rear, this.rearLight], [car.front, this.frontLight]);
      const { x, front, back, radius, wide } = car.wheels;
      this.radii = [radius, radius, radius, radius];
      this.wheels = [[-x, front], [x, front], [-x, back], [x, back]].map(([side, z]) => {
        const wheel = this.wheel(radius, wide, Math.sign(side!));
        wheel.position.set(side!, radius, z!);
        return wheel;
      });
    } else {
      parts.push([this.models.get(look.model)!.clone(), this.painted], [look.rear, this.rearLight], [look.front, this.frontLight]);
      this.radii = [];
      this.wheels = [...this.models].filter(([name]) => name.startsWith(`${look.model}/`)).map(([, shape]) => {
        // Moves the wheel to its own center, so that it can turn.
        const own = shape.clone();
        own.computeBoundingBox();
        const middle = own.boundingBox!.getCenter(new THREE.Vector3());
        const wheel = new THREE.Mesh(own.translate(-middle.x, -middle.y, -middle.z), this.painted);
        wheel.castShadow = true;
        wheel.position.copy(middle);
        this.radii.push((own.boundingBox!.max.y - own.boundingBox!.min.y) / 2);
        return wheel;
      });
    }
    const rear = parts.find(([, material]) => material === this.rearLight)![0];
    rear.computeBoundingBox();
    const { min, max } = rear.boundingBox!;
    for (const side of [-1, 1]) this.soft.halo(side * (max.x - 0.1), (min.y + max.y) / 2, max.z + 0.05, 0.32 + 0.3 * half, 1, 0.16, 0.08);
    this.soft.end();
    for (const [shape, material] of parts) {
      const mesh = new THREE.Mesh(shape, material);
      mesh.castShadow = true;
      this.body.add(mesh);
    }
    if (this.wheels.length > 0) this.group.add(...this.wheels);
  }

  private wheel(radius: number, wide: number, out: number) {
    const tire = one(
      new THREE.CylinderGeometry(radius, radius, wide, 24, 1, true).rotateZ(Math.PI / 2),
      new THREE.RingGeometry(radius * 0.68, radius, 24).rotateY((out * Math.PI) / 2).translate((out * wide) / 2, 0, 0),
      new THREE.CircleGeometry(radius * 0.7, 24).rotateY((out * Math.PI) / 2).translate(out * (wide / 2 - 0.06), 0, 0),
    );
    const spokes = Array.from({ length: 5 }, (_, i) => new THREE.BoxGeometry(0.03, radius * 0.66, 0.07).translate(0, radius * 0.35, 0).rotateX((i / 5) * 2 * Math.PI).translate(out * (wide / 2 - 0.03), 0, 0));
    const rim = one(...spokes, new THREE.TorusGeometry(radius * 0.68, 0.02, 6, 24).rotateY(Math.PI / 2).translate((out * wide) / 2, 0, 0), new THREE.CylinderGeometry(0.06, 0.06, 0.05, 10).rotateZ(Math.PI / 2).translate(out * (wide / 2 - 0.02), 0, 0));
    const both = new THREE.Group();
    for (const [shape, material] of [[tire, this.dark], [rim, this.rim]] as const) {
      const mesh = new THREE.Mesh(shape, material);
      mesh.castShadow = true;
      both.add(mesh);
    }
    return both;
  }

  glowAtOnce() {
    this.glowing = 1;
  }

  /** Sets the reflections of the paint and the glass. */
  setSky(picture: THREE.Texture, strength: number) {
    for (const material of [this.painted, this.paint, this.glass, this.dark, this.trim, this.rim]) {
      material.envMap = picture;
      material.envMapIntensity = strength;
    }
  }

  setLamps(on: boolean) {
    this.isLit = on;
    // Left out by day, because a light costs the same for every pixel, however dark it is.
    this.lamps.visible = on;
    this.lamps.intensity = 110;
    this.rearLight.color.setHex(on ? 0xff2a1c : 0xb01812);
  }

  showCue(on: boolean) {
    this.hasCue = on;
  }

  showLights(on: boolean) {
    this.hasLights = on;
  }

  /** `hasShadows` is false once they are left out. The contact shadow under the car is then darker. */
  update(seconds: number, speed: number, heading: number, onTarget: boolean, hasShadows: boolean) {
    if (seconds <= 0) return;
    this.seconds += seconds;
    for (let i = 0; i < this.wheels.length; i++) this.wheels[i]!.rotation.x -= (speed * seconds) / this.radii[i]!;
    // The car leans a little in bends, and pitches when it speeds up or stops.
    const bend = this.lastHeading === null ? 0 : (heading - this.lastHeading) / seconds;
    const pull = (speed - this.lastSpeed) / seconds;
    this.lastHeading = heading;
    this.lastSpeed = speed;
    const follow = Math.min(1, seconds * 4);
    this.roll += (Math.max(-0.05, Math.min(0.05, bend * speed * 0.03)) - this.roll) * follow;
    this.nod += (Math.max(-0.03, Math.min(0.03, pull * 0.006)) - this.nod) * follow;
    const shake = Math.min(1, speed / 12) * (this.frame.long > 6 ? 0 : 0.005);
    this.body.rotation.set(this.nod, 0, this.roll);
    this.body.position.y = shake * (Math.sin(this.seconds * 17) + Math.sin(this.seconds * 11.3));
    // Flames stay at their pipes. All other particles come from the wheels or lie on the road.
    if (this.flames) {
      this.cue.mesh.rotation.copy(this.body.rotation);
      this.cue.mesh.position.copy(this.body.position);
    }
    this.softness.shade.value = hasShadows ? 0.38 : 0.62;
    this.softness.shine.value = 0.8;
    this.soft.show(true, this.isLit && this.hasLights);
    const step = seconds / config.motion.glowSeconds;
    this.glowing = Math.min(1, Math.max(0, this.glowing + (onTarget ? step : -step)));
    const strength = this.hasCue ? this.glowing : 0;
    this.glow.opacity = strength * 0.4;
    this.halo.visible = strength > 0;
    this.cue.update(this.seconds, strength);
  }
}
