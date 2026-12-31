import * as THREE from "three";
import { mergeGeometries } from "three/examples/jsm/utils/BufferGeometryUtils.js";
import { occlusion, PARTS, windowsOf } from "./bake.ts";
import { mulberry } from "./random.ts";
import type { MadeName } from "./themes.ts";

/**
 * Roadside shapes that are built here from simple ones. The others come from the asset packs (models.ts). Each is a
 * single mesh with vertex colors, so all instances of a plant are one draw call. White parts take the color of the
 * instance.
 */
export function makePlants(): Record<MadeName, THREE.BufferGeometry> {
  const made = {
    pine: pine(), tree: tree(), rock: rock(), grass: grass(), flower: flower(), palm: palm(), bush: bush(), cypress: cypress(),
    house: house(0xf6efe2, 0xc4623e, 0.55), chalet: house(0x9a6b45, 0x5b3a2a, 0.95), parasol: parasol(),
    lamp: lamp(false), neonLamp: lamp(true), island: island(), cloud: cloud(), neonTower: neonTower(), neonSign: neonSign(), pylon: pylon(), wheat: wheat(), corn: corn(), ledge: ledge(), standBase: standBase(),
  };
  for (const name of ["pine", "tree", "palm", "bush", "cypress", "house", "chalet", "island", "neonTower", "neonSign", "ledge", "standBase"] as const) shut(made[name]);
  return made;
}

const color = new THREE.Color();
const WHITE = 0xffffff;

/** Flat faces in one color, darker toward `dark` at the bottom. Removes the attributes in which the shapes differ. */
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

function join(...parts: THREE.BufferGeometry[]) {
  for (const one of parts) if (!one.hasAttribute("extra")) shine(one, 0);
  return mergeGeometries(parts)!;
}

/**
 * The night light for surface.ts: 0.75 a lamp, 0.5 a wall with rows of windows. The other three numbers are as in
 * tools/make-models.ts.
 */
function shine(shape: THREE.BufferGeometry, value: number) {
  const { count, array } = shape.getAttribute("position");
  const extra = new Uint8Array(count * 4);
  for (let i = 0; i < count; i++) extra[i * 4] = Math.round(value * 255);
  if (value === 0.5) {
    const windows = windowsOf(array, () => true);
    for (let i = 0; i < count; i++) extra.set([Math.round(windows[i * 2 + 1]! * PARTS), 0, Math.round(windows[i * 2]! * PARTS)], i * 4 + 1);
  }
  return shape.setAttribute("extra", new THREE.BufferAttribute(extra, 4, true));
}

/** Bakes the ambient occlusion of the shape, for example under a roof. */
function shut(shape: THREE.BufferGeometry) {
  const extra = shape.getAttribute("extra") as THREE.BufferAttribute;
  occlusion(shape.getAttribute("position").array, shape.getAttribute("normal").array, 1.6, 20).forEach((value, i) => extra.setZ(i, value));
}

/** Moves every vertex a little. Vertices in the same place move together, so no gaps open. */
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

/** Each blade is one triangle that is visible from both sides. */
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
  // The blades have the normals of the ground, or half of them would be black.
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
  // Makes the trunk lean and bend.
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
    // A leaf with a ridge in the middle, and a side hanging down left and right.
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
  // Mirroring turned the faces of one of them inside out, so turn them back.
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

const block = (w: number, h: number, d: number, x: number, y: number, z: number, hex = WHITE, dark = 1) => part(new THREE.BoxGeometry(w, h, d).translate(x, y, z), hex, dark);

/** Its arm reaches over the road, which is at -z. */
function lamp(isNeon: boolean) {
  const post = isNeon ? 0x2a2c40 : 0x5c6068;
  return join(
    trunk(0.09, 0.06, 6.6, post), block(0.09, 0.09, 1.7, 0, 6.6, -0.8, post),
    shine(isNeon ? block(0.16, 0.14, 1.5, 0, 6.48, -0.85) : block(0.26, 0.1, 0.7, 0, 6.52, -1.45, 0xfff0d0), 0.75),
    ...(isNeon ? [shine(block(0.05, 5, 0.05, 0, 3.6, -0.11), 0.75)] : []),
  );
}

/** A piece of meadow with trees that floats in the air. Its top is at 0. */
function island() {
  const ground = part(crumple(new THREE.ConeGeometry(6.5, 8, 11, 3), 0.14, 71).rotateX(Math.PI).translate(0, -4.6, 0), 0xb98a63, 0.55);
  const top = part(crumple(new THREE.CylinderGeometry(6.9, 6.3, 1.3, 11, 1), 0.05, 72).translate(0, -0.65, 0), 0x79c25a, 0.75);
  const trees = ([[-2.6, -1.4, 1], [2.4, 1.2, 1.25], [0.4, -3.2, 0.8], [-1.2, 3, 0.9]] as const).flatMap(([x, z, size], i) => [
    part(new THREE.CylinderGeometry(0.16, 0.24, 1.4, 6).scale(size, size, size).translate(x, 0.6 * size, z), 0x8a5f42),
    part(crumple(new THREE.IcosahedronGeometry(1.5 * size, 1), 0.1, 73 + i).translate(x, 2.4 * size, z), i % 2 === 0 ? 0x4fae55 : 0x66c05c, 0.6),
  ]);
  return join(ground, top, ...trees);
}

function cloud() {
  const puffs = [[0, 0, 0, 3.4], [3.6, -0.4, 0.5, 2.5], [-3.7, -0.5, -0.3, 2.7], [1.6, 1.5, -0.6, 2.4], [-1.7, 1.3, 0.7, 2.2], [6.2, -1, 0, 1.6], [-6.3, -1.1, 0.2, 1.7]] as const;
  // Flat below, and bright everywhere: a cloud has no dark side.
  return join(...puffs.map(([x, y, z, radius]) => shine(part(new THREE.IcosahedronGeometry(radius, 2).scale(1, 0.72, 1).translate(x, y, z), WHITE, 0.86), 0.2)));
}

/** Steps back twice, with lines of light along its edges. */
function neonTower() {
  const steps = [[15, 34, 0], [11.5, 20, 34], [7, 12, 54]] as const;
  return join(...steps.flatMap(([wide, tall, from]) => [
    shine(block(wide, tall, wide, 0, from + tall / 2, 0, 0xb8bce0), 0.5),
    ...([[-1, -1], [1, -1], [-1, 1], [1, 1]] as const).map(([x, z]) => shine(block(0.35, tall, 0.35, (x * wide) / 2, from + tall / 2, (z * wide) / 2), 0.75)),
    ...([[0, 1], [0, -1], [1, 0], [-1, 0]] as const).map(([x, z]) => shine(block(z === 0 ? 0.35 : wide, 0.35, z === 0 ? wide : 0.35, (x * wide) / 2, from + tall, (z * wide) / 2), 0.75)),
  ]), block(0.4, 10, 0.4, 0, 71, 0, 0x40456a));
}

/** A tall board on a post. It shows bars and rings, never words. */
function neonSign() {
  const frame = ([[-1.5, 0], [1.5, 0]] as const).map(([x]) => shine(block(0.14, 5.4, 0.14, x, 5.6, 0), 0.75));
  const bars = [3.1, 8.2].map((y) => shine(block(3.1, 0.14, 0.14, 0, y, 0), 0.75));
  const ring = shine(part(new THREE.TorusGeometry(0.85, 0.12, 6, 20).translate(0, 6.7, 0.2), WHITE), 0.75);
  const lines = [4.1, 4.7].map((y, i) => shine(block(i === 0 ? 2.1 : 1.4, 0.2, 0.5, 0, y, 0), 0.75));
  return join(block(0.2, 3.2, 0.2, 0, 1.5, 0, 0x2a2c40), block(2.9, 5.1, 0.3, 0, 5.6, 0, 0x15162a), ...frame, ...bars, ring, ...lines);
}

/** The leaves are lit from above like the ground, or half of them would be black. */
function litFromAbove(shape: THREE.BufferGeometry) {
  const normal = shape.getAttribute("normal");
  for (let i = 0; i < normal.count; i++) normal.setXYZ(i, 0, 1, 0);
  return shape;
}

/** A tuft of grain: thin stalks with heavy heads. */
function wheat() {
  const random = mulberry(17);
  const corners: number[] = [];
  for (let i = 0; i < 9; i++) {
    const [x, z, tall, turn] = [(random() - 0.5) * 1.3, (random() - 0.5) * 1.3, 0.85 + 0.35 * random(), random() * Math.PI];
    const [dx, dz] = [Math.cos(turn), Math.sin(turn)];
    corners.push(x - 0.02 * dx, 0, z - 0.02 * dz, x + 0.02 * dx, 0, z + 0.02 * dz, x, tall, z);
    corners.push(x - 0.06 * dx, tall, z - 0.06 * dz, x + 0.06 * dx, tall, z + 0.06 * dz, x, tall + 0.26, z);
    corners.push(x + 0.06 * dx, tall, z + 0.06 * dz, x - 0.06 * dx, tall, z - 0.06 * dz, x, tall - 0.12, z);
  }
  return litFromAbove(part(new THREE.BufferGeometry().setAttribute("position", new THREE.Float32BufferAttribute(corners, 3)), WHITE, 0.62));
}

function corn() {
  const corners: number[] = [];
  for (let i = 0; i < 7; i++) {
    const [turn, y] = [i * 2.4, 0.35 + i * 0.24];
    const [dx, dz] = [Math.cos(turn), Math.sin(turn)];
    // The leaf goes up, and then hangs down at the end.
    corners.push(-0.06 * dz, y, 0.06 * dx, 0.06 * dz, y, -0.06 * dx, 0.42 * dx, y + 0.3, 0.42 * dz);
    corners.push(0.3 * dx, y + 0.22, 0.3 * dz, 0.42 * dx - 0.05 * dz, y + 0.3, 0.42 * dz + 0.05 * dx, 0.75 * dx, y + 0.05, 0.75 * dz);
  }
  const leaves = litFromAbove(part(new THREE.BufferGeometry().setAttribute("position", new THREE.Float32BufferAttribute(corners, 3)), 0x6fa544, 0.6));
  return join(part(new THREE.CylinderGeometry(0.025, 0.04, 2.1, 4, 1, true).translate(0, 1.05, 0), 0x7fae4e, 0.6), leaves,
    part(new THREE.ConeGeometry(0.07, 0.36, 5).translate(0.09, 1.25, 0.03), 0xf0c04a), part(new THREE.ConeGeometry(0.08, 0.35, 4).translate(0, 2.25, 0), 0xd9b765));
}

/** A thin column of light at the edge of the road. */
const pylon = () => join(block(0.34, 0.5, 0.34, 0, 0.2, 0, 0x2a2c40), shine(block(0.14, 3.4, 0.14, 0, 2, 0), 0.75));

/** An outline of side (positive is away from the road) and height, `wide` along the road. */
function rib(outline: readonly (readonly [number, number])[], wide: number, along = 0) {
  const shape = new THREE.Shape(outline.map(([side, up]) => new THREE.Vector2(side, up)));
  return new THREE.ExtrudeGeometry(shape, { depth: wide, bevelEnabled: false }).translate(0, 0, -wide / 2).rotateY(-Math.PI / 2).translate(along, 0, 0);
}

const [CONCRETE, RED] = [0xe4dfd5, 0xd8413a];

/** Carries a flag beside a road in the air. Its top is at 0, and its beams go on below the deck. */
function ledge() {
  const beam = [[1.4, -0.3], [-2.2, -0.3], [-7.4, -0.5], [-7.4, -1.05], [-2.4, -1.05], [1.4, -0.5]] as const;
  return join(
    part(new THREE.BoxGeometry(3.4, 0.3, 4.3).translate(0, -0.15, -0.45), CONCRETE),
    part(new THREE.BoxGeometry(3.44, 0.12, 0.08).translate(0, -0.1, 1.72), RED),
    part(rib(beam, 0.35, -1.1), CONCRETE, 0.8), part(rib(beam, 0.35, 1.1), CONCRETE, 0.8),
  );
}

/** The floor below a grandstand whose middle is 17 m from the road, and a solid ramp from there to the deck. */
function standBase() {
  return join(
    part(new THREE.BoxGeometry(13.4, 0.5, 13.6).translate(0, -0.27, 0), CONCRETE),
    part(new THREE.BoxGeometry(13.46, 0.14, 0.08).translate(0, -0.16, -6.82), RED),
    part(rib([[5.5, -0.4], [-6.6, -0.02], [-11.6, 0.95], [-17, 0.9], [-17, 0.3], [-11, -0.1], [-6, -1.9], [-3, -1.9]], 4.6), CONCRETE, 0.8),
  );
}
