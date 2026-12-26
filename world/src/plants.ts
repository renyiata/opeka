import * as THREE from "three";
import { mergeGeometries } from "three/examples/jsm/utils/BufferGeometryUtils.js";
import { mulberry } from "./random.ts";
import type { PlantName } from "./themes.ts";

/**
 * Every shape beside the road, made here from simple ones. Each is a single mesh with its colors in the corners, so all
 * trees of a kind are one draw call. White parts take the color of the instance.
 */
export function makePlants(): Record<PlantName, THREE.BufferGeometry> {
  return {
    pine: pine(), tree: tree(), rock: rock(), grass: grass(), flower: flower(), palm: palm(), bush: bush(), cypress: cypress(),
    house: house(0xf6efe2, 0xc4623e, 0.55), chalet: house(0x9a6b45, 0x5b3a2a, 0.95), parasol: parasol(),
  };
}

const color = new THREE.Color();
const WHITE = 0xffffff;

/** Flat faces in one color, darker towards `dark` at the bottom. Drops what the shapes would otherwise differ in. */
function part(shape: THREE.BufferGeometry, hex: number, dark = 1): THREE.BufferGeometry {
  const flat = shape.index ? shape.toNonIndexed() : shape;
  flat.computeVertexNormals();
  flat.deleteAttribute("uv");
  flat.computeBoundingBox();
  const { min, max } = flat.boundingBox!;
  const at = flat.getAttribute("position");
  const colors = new Float32Array(at.count * 3);
  for (let i = 0; i < at.count; i++) {
    const up = (at.getY(i) - min.y) / Math.max(0.001, max.y - min.y);
    color.setHex(hex).multiplyScalar(dark + (1 - dark) * up).toArray(colors, i * 3);
  }
  flat.setAttribute("color", new THREE.BufferAttribute(colors, 3));
  return flat;
}

const join = (...parts: THREE.BufferGeometry[]) => mergeGeometries(parts)!;

/** Moves every corner a little, the same for corners in one place, so no gaps open. */
function crumple(shape: THREE.BufferGeometry, by: number, seed: number) {
  const at = shape.getAttribute("position");
  const moved = new Map<string, number>();
  const random = mulberry(seed);
  for (let i = 0; i < at.count; i++) {
    const key = [at.getX(i), at.getY(i), at.getZ(i)].map((value) => value.toFixed(3)).join();
    const factor = moved.get(key) ?? 1 + (random() - 0.5) * 2 * by;
    moved.set(key, factor);
    at.setXYZ(i, at.getX(i) * factor, at.getY(i) * factor, at.getZ(i) * factor);
  }
  return shape;
}

const trunk = (bottom: number, top: number, height: number, hex = 0x6b4c36) => part(new THREE.CylinderGeometry(top, bottom, height, 6, 1, true).translate(0, height / 2, 0), hex, 0.7);
const blob = (radius: number, x: number, y: number, z: number, seed: number, flat = 1) =>
  part(crumple(new THREE.IcosahedronGeometry(radius, 1), 0.12, seed).scale(1, flat, 1).translate(x, y, z), WHITE, 0.55);

function pine() {
  const layers = [[1.95, 2.6, 1.1], [1.6, 2.4, 2.5], [1.2, 2.2, 3.9], [0.78, 2, 5.2]] as const;
  return join(
    trunk(0.24, 0.16, 1.5),
    ...layers.map(([radius, height, y], i) => part(crumple(new THREE.ConeGeometry(radius, height, 9, 1), 0.06, i + 3).rotateY(i).translate(0, y + height / 2, 0), WHITE, 0.5)),
  );
}

const tree = () => join(trunk(0.26, 0.17, 2.2), blob(1.7, 0, 3.6, 0, 5, 0.95), blob(1.25, 1.15, 3, 0.35, 6), blob(1.15, -0.95, 3.1, -0.55, 7), blob(1, 0.1, 4.9, 0.1, 8));
const bush = () => join(blob(0.9, 0, 0.45, 0, 9, 0.8), blob(0.65, 0.8, 0.35, 0.2, 10, 0.8), blob(0.6, -0.65, 0.3, 0.4, 11, 0.8));
const rock = () => part(crumple(new THREE.IcosahedronGeometry(1, 1), 0.2, 12).scale(1.25, 0.85, 1).translate(0, 0.3, 0), WHITE, 0.7);
const cypress = () => join(trunk(0.16, 0.12, 0.8), part(crumple(new THREE.SphereGeometry(1, 8, 8), 0.07, 13).scale(0.85, 3.5, 0.85).translate(0, 4, 0), WHITE, 0.55));

/** One blade is one triangle, seen from both sides. */
function blades(count: number, height: number, seed: number, hex: number) {
  const random = mulberry(seed);
  const corners: number[] = [];
  for (let i = 0; i < count; i++) {
    const turn = random() * 2 * Math.PI;
    const [x, z] = [(random() - 0.5) * 0.7, (random() - 0.5) * 0.7];
    const [dx, dz] = [Math.cos(turn) * 0.055, Math.sin(turn) * 0.055];
    const tall = height * (0.6 + 0.5 * random());
    corners.push(x - dx, 0, z - dz, x + dx, 0, z + dz, x + (random() - 0.5) * 0.45, tall, z + (random() - 0.5) * 0.45);
  }
  const shape = part(new THREE.BufferGeometry().setAttribute("position", new THREE.Float32BufferAttribute(corners, 3)), hex, 0.6);
  // Lit like the ground they stand on, or half of them would be black.
  const normal = shape.getAttribute("normal");
  for (let i = 0; i < normal.count; i++) normal.setXYZ(i, 0, 1, 0);
  return shape;
}

const grass = () => blades(11, 0.75, 14, WHITE);

function flower() {
  const random = mulberry(16);
  const heads = Array.from({ length: 4 }, () => part(new THREE.OctahedronGeometry(0.1).scale(1, 0.6, 1).translate((random() - 0.5) * 0.7, 0.45 + 0.2 * random(), (random() - 0.5) * 0.7), WHITE));
  return join(blades(7, 0.5, 15, 0x4f7a34), ...heads);
}

function palm() {
  const parts: THREE.BufferGeometry[] = [];
  // The trunk leans and bends.
  const bend = (y: number) => 0.035 * y * y;
  const pieces = 7;
  const tall = 7;
  for (let i = 0; i < pieces; i++) {
    const [y0, y1] = [(i / pieces) * tall, ((i + 1) / pieces) * tall];
    const piece = new THREE.CylinderGeometry(0.2 - 0.012 * i, 0.25 - 0.012 * i, y1 - y0, 7, 1, true).translate(0, (y1 - y0) / 2, 0);
    piece.rotateZ(-Math.atan((bend(y1) - bend(y0)) / (y1 - y0))).translate(bend(y0), y0, 0);
    parts.push(part(piece, i % 2 === 0 ? 0x9b7c58 : 0x8a6c4b));
  }
  const top = new THREE.Vector3(bend(tall), tall, 0);
  for (let leaf = 0; leaf < 11; leaf++) {
    const turn = (leaf / 11) * 2 * Math.PI + (leaf % 2) * 0.2;
    const lift = leaf % 2 === 0 ? 0.55 : 0.95;
    const corners: number[] = [];
    const steps = 6;
    // A ridge in the middle, with a side hanging down left and right.
    const at = (step: number, side: number) => {
      const t = step / steps;
      const along = 3.5 * t;
      const wide = 0.62 * Math.sin(Math.PI * Math.min(1, 0.12 + 0.88 * t)) * side;
      return [along, lift * 1.9 * t - 3.1 * t * t - Math.abs(wide) * 0.75, wide] as const;
    };
    for (let step = 0; step < steps; step++) {
      for (const side of [-1, 1]) {
        const [a, b, c, d] = [at(step, 0), at(step + 1, 0), at(step, side), at(step + 1, side)];
        corners.push(...a, ...b, ...c, ...b, ...d, ...c);
      }
    }
    const shape = new THREE.BufferGeometry().setAttribute("position", new THREE.Float32BufferAttribute(corners, 3)).rotateY(turn).translate(top.x, top.y, top.z);
    const made = part(shape, leaf % 3 === 0 ? 0x5fa04a : 0x4a8c42, 0.7);
    const normal = made.getAttribute("normal");
    for (let i = 0; i < normal.count; i++) if (normal.getY(i) < 0) normal.setXYZ(i, -normal.getX(i), -normal.getY(i), -normal.getZ(i));
    parts.push(made);
  }
  for (let i = 0; i < 3; i++) parts.push(part(new THREE.IcosahedronGeometry(0.17, 0).translate(top.x + 0.2 * Math.cos(i * 2.1), top.y - 0.2, 0.2 * Math.sin(i * 2.1)), 0x6a4a2c));
  return join(...parts);
}

/** Walls, a roof with an overhang, windows and a door. */
function house(wall: number, roof: number, steep: number) {
  const [wide, deep, tall] = [6, 7.5, 3.6];
  const rise = (wide / 2) * steep;
  const box = (w: number, h: number, d: number, x: number, y: number, z: number, hex: number) => part(new THREE.BoxGeometry(w, h, d).translate(x, y, z), hex);
  const gable = new THREE.BufferGeometry().setAttribute(
    "position",
    new THREE.Float32BufferAttribute([-1, 1].flatMap((end) => {
      const z = (end * deep) / 2;
      const corners = [[-wide / 2, tall, z], [wide / 2, tall, z], [0, tall + rise, z]];
      return (end > 0 ? corners : corners.reverse()).flat();
    }), 3),
  );
  const slope = Math.atan(steep);
  const long = Math.hypot(wide / 2, rise) + 0.6;
  const roofs = [-1, 1].map((side) =>
    part(new THREE.BoxGeometry(long, 0.22, deep + 1.1).translate(-long / 2 + 0.02, 0, 0).rotateZ(slope).applyMatrix4(new THREE.Matrix4().makeScale(-side, 1, 1)).translate(0, tall + rise + 0.12, 0), roof, 0.8));
  // Mirroring turned the faces of one of them inside out.
  for (const one of roofs) facesOut(one);
  const windows = [-1, 1].flatMap((side) => [-2.3, 0, 2.3].map((z) => box(0.1, 1.1, 0.9, side * (wide / 2 + 0.02), 1.9, z, 0x39444f)));
  return join(
    box(wide, tall + 2, deep, 0, tall / 2 - 1, 0, wall), part(gable, wall), ...roofs, ...windows,
    box(1.1, 2.1, 0.1, 0, 1.05, deep / 2 + 0.02, 0x5c4030), box(1.2, 1, 0.1, -1.9, 1.9, deep / 2 + 0.02, 0x39444f), box(1.2, 1, 0.1, 1.9, 1.9, deep / 2 + 0.02, 0x39444f),
    box(1.2, 1, 0.1, 0, 1.9, -deep / 2 - 0.02, 0x39444f),
  );
}

function facesOut(shape: THREE.BufferGeometry) {
  const at = shape.getAttribute("position");
  const [a, b, c] = [new THREE.Vector3(), new THREE.Vector3(), new THREE.Vector3()];
  shape.computeBoundingBox();
  const middle = shape.boundingBox!.getCenter(new THREE.Vector3());
  for (let i = 0; i < at.count; i += 3) {
    a.fromBufferAttribute(at, i);
    b.fromBufferAttribute(at, i + 1);
    c.fromBufferAttribute(at, i + 2);
    const normal = b.clone().sub(a).cross(c.clone().sub(a));
    if (normal.dot(a.clone().add(b).add(c).divideScalar(3).sub(middle)) >= 0) continue;
    at.setXYZ(i + 1, c.x, c.y, c.z);
    at.setXYZ(i + 2, b.x, b.y, b.z);
  }
  shape.computeVertexNormals();
}

/** With a towel beside it. */
function parasol() {
  const parts: THREE.BufferGeometry[] = [part(new THREE.CylinderGeometry(0.04, 0.04, 2.3, 5).translate(0, 1.15, 0), 0xe8e2d5)];
  for (let i = 0; i < 8; i++) {
    parts.push(part(new THREE.ConeGeometry(1.5, 0.55, 1, 1, true, (i / 8) * 2 * Math.PI, Math.PI / 4).translate(0, 2.3, 0), i % 2 === 0 ? 0xe2573f : WHITE));
  }
  parts.push(part(new THREE.BoxGeometry(0.8, 0.05, 1.8).translate(1.5, 0.1, 0.2), 0x3f9fc4), part(new THREE.BoxGeometry(0.8, 0.05, 1.8).translate(-1.4, 0.1, -0.2), 0xf2c14b));
  return join(...parts);
}
