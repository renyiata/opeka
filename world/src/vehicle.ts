import * as THREE from "three";
import { mergeGeometries } from "three/examples/jsm/utils/BufferGeometryUtils.js";
import { config } from "./config.ts";
import type { ThemeName } from "./messages.ts";

/** A slice of a body: how far back, how wide, and from where to where it goes up. Rounder with a smaller `square`. */
interface Slice {
  z: number;
  half: number;
  from: number;
  to: number;
  square?: number;
}

const AROUND = 28;

/** A smooth skin over slices, closed at both ends. */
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
/** One mesh from many shapes of the same material. */
const one = (...shapes: THREE.BufferGeometry[]) => mergeGeometries(shapes.map((shape) => {
  const flat = shape.index ? shape.toNonIndexed() : shape;
  flat.deleteAttribute("uv");
  return flat;
}))!;

/** What a car is made of. The front is at -z. */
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
      // The roof, its scoop and the big wing of a rally car.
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
      new THREE.CylinderGeometry(0.06, 0.06, 0.16, 10).rotateX(Math.PI / 2).translate(0.5, 0.36, 1.99),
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

const CARS: Record<ThemeName, () => Car> = { mountain: rallyCar, coast: sportsCar };

/** The car of a theme. Its light trail is the only sign of effort, and there is no sign for missing the target (VIEW-10). */
export class Vehicle {
  readonly group = new THREE.Group();
  /** Rolls and nods. The wheels and the trail stay on the road. */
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
  private readonly shade: THREE.Mesh;
  private theme: ThemeName | null = null;
  private glowing = 0;
  private lastSpeed = 0;
  private lastHeading: number | null = null;
  private nod = 0;
  private roll = 0;
  private seconds = 0;

  constructor() {
    this.shade = new THREE.Mesh(
      new THREE.PlaneGeometry(2.3, 4.5).rotateX(-Math.PI / 2),
      new THREE.MeshBasicMaterial({ color: 0, transparent: true, opacity: 0.4, depthWrite: false }),
    );
    this.shade.position.y = 0.03;

    this.glow = new THREE.MeshBasicMaterial({ color: 0x7fe3ff, transparent: true, opacity: 0, vertexColors: true, depthWrite: false, blending: THREE.AdditiveBlending, fog: false });
    for (const side of [-0.72, 0.72]) {
      const trail = new THREE.PlaneGeometry(0.34, 6).rotateX(-Math.PI / 2);
      // Bright at the car and gone at its end.
      const fade = new Float32Array([1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0, 0]);
      trail.setAttribute("color", new THREE.BufferAttribute(fade, 3));
      const mesh = new THREE.Mesh(trail, this.glow);
      mesh.position.set(side, 0.5, 5.1);
      this.group.add(mesh);
    }
    const halo = new THREE.Mesh(new THREE.CircleGeometry(1.5, 24).rotateX(-Math.PI / 2), this.glow);
    const white = new Float32Array(halo.geometry.getAttribute("position").count * 3);
    white.fill(0.45, 0, 3);
    halo.geometry.setAttribute("color", new THREE.BufferAttribute(white, 3));
    halo.scale.set(1.2, 1, 2);
    halo.position.y = 0.08;

    this.lamps.position.set(0, 1.2, -1.8);
    this.lamps.target.position.set(0, -0.5, -25);
    this.group.add(this.shade, halo, this.lamps, this.lamps.target, this.body);
  }

  setTheme(theme: ThemeName) {
    if (this.theme === theme) return;
    this.theme = theme;
    for (const old of [this.body, ...this.wheels]) {
      old.traverse((child) => { if (child instanceof THREE.Mesh) (child.geometry as THREE.BufferGeometry).dispose(); });
    }
    this.group.remove(...this.wheels);
    this.body.clear();
    const car = CARS[theme]();
    this.paint.color.setHex(car.paint);
    this.trim.color.setHex(car.trimColor);
    this.rim.color.setHex(car.wheels.rim);
    const parts: [THREE.BufferGeometry, THREE.Material][] = [
      [car.body, this.paint], [car.glass, this.glass], [car.dark, this.dark], [car.trim, this.trim], [car.rear, this.rearLight], [car.front, this.frontLight],
    ];
    for (const [shape, material] of parts) {
      const mesh = new THREE.Mesh(shape, material);
      mesh.castShadow = true;
      this.body.add(mesh);
    }
    const { x, front, back, radius, wide } = car.wheels;
    this.wheels = [[-x, front], [x, front], [-x, back], [x, back]].map(([side, z]) => {
      const wheel = this.wheel(radius, wide, Math.sign(side!));
      wheel.position.set(side!, radius, z!);
      return wheel;
    });
    this.group.add(...this.wheels);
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

  /** What the paint and the glass reflect. */
  setSky(picture: THREE.Texture, strength: number) {
    for (const material of [this.paint, this.glass, this.dark, this.trim, this.rim]) {
      material.envMap = picture;
      material.envMapIntensity = strength;
    }
  }

  setLamps(on: boolean) {
    this.lamps.intensity = on ? 110 : 0;
    this.rearLight.color.setHex(on ? 0xff2a1c : 0xb01812);
  }

  /** `hasShadows` is false once they are left out: the plain dark spot under the car then does alone. */
  update(seconds: number, speed: number, heading: number, onTarget: boolean, hasShadows: boolean) {
    if (seconds <= 0) return;
    this.seconds += seconds;
    for (const wheel of this.wheels) wheel.rotation.x -= (speed * seconds) / 0.36;
    // It leans a little in bends, and nods when it pulls away or stops.
    const bend = this.lastHeading === null ? 0 : (heading - this.lastHeading) / seconds;
    const pull = (speed - this.lastSpeed) / seconds;
    this.lastHeading = heading;
    this.lastSpeed = speed;
    const follow = Math.min(1, seconds * 4);
    this.roll += (Math.max(-0.05, Math.min(0.05, bend * speed * 0.03)) - this.roll) * follow;
    this.nod += (Math.max(-0.03, Math.min(0.03, pull * 0.006)) - this.nod) * follow;
    const shake = Math.min(1, speed / 12) * 0.008;
    this.body.rotation.set(this.nod, 0, this.roll);
    this.body.position.y = shake * (Math.sin(this.seconds * 17) + Math.sin(this.seconds * 11.3));
    (this.shade.material as THREE.MeshBasicMaterial).opacity = hasShadows ? 0.3 : 0.45;
    const step = seconds / config.motion.glowSeconds;
    this.glowing = Math.min(1, Math.max(0, this.glowing + (onTarget ? step : -step)));
    this.glow.opacity = this.glowing * 0.85;
  }
}
