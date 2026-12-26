/**
 * Writes models/models.glb from the unpacked asset packs: `node tools/make-models.ts <folder of the packs>`. Only needed
 * when tools/models.ts or src/bake.ts changes. The colors of the packs' small palette pictures go into the corners of the models, so
 * the view needs no pictures, and one material and one light serve them all.
 */
import { readdirSync, readFileSync, writeFileSync } from "node:fs";
import { basename, dirname, join } from "node:path";
import { inflateSync } from "node:zlib";
import { islands, occlusion, PARTS, windowsOf } from "../src/bake.ts";
import { MODELS, type Source } from "./models.ts";

interface Shape {
  /** 3 numbers for each corner. Colors are linear. */
  positions: number[];
  normals: number[];
  colors: number[];
  /** 1 where a window or lamp shines at night. */
  glow: number[];
  /** Written by [bake]: 4 bytes for each corner, as surface.ts reads them. */
  extra: number[];
  index: number[];
}
interface Picture { width: number; height: number; pixels: Uint8Array }
interface Node { name?: string; mesh?: number; children?: number[]; translation?: number[]; rotation?: number[]; scale?: number[]; matrix?: number[] }

const packs = process.argv[2];
if (!packs) throw new Error("Which folder has the unpacked packs?");
const newShape = (): Shape => ({ positions: [], normals: [], colors: [], glow: [], extra: [], index: [] });
const linear = (value: number) => (value <= 0.04045 ? value / 12.92 : ((value + 0.055) / 1.055) ** 2.4);

/** PNG with 8 bits for each part, which is all that the packs have. */
function readPng(file: string): Picture {
  const bytes = readFileSync(file);
  const [width, height, depth, kind, interlaced] = [bytes.readUInt32BE(16), bytes.readUInt32BE(20), bytes[24]!, bytes[25]!, bytes[28]!];
  const parts = { 2: 3, 3: 1, 6: 4 }[kind];
  if (depth !== 8 || !parts || interlaced) throw new Error(`${file}: a kind of PNG that isn't read here`);
  const data: Buffer[] = [];
  let palette = Buffer.alloc(0);
  for (let at = 8; at < bytes.length; ) {
    const [long, name] = [bytes.readUInt32BE(at), bytes.toString("latin1", at + 4, at + 8)];
    const body = bytes.subarray(at + 8, at + 8 + long);
    if (name === "IDAT") data.push(body);
    if (name === "PLTE") palette = body;
    at += long + 12;
  }
  const raw = inflateSync(Buffer.concat(data));
  const row = width * parts;
  const out = new Uint8Array(row * height);
  for (let y = 0; y < height; y++) {
    const filter = raw[y * (row + 1)]!;
    for (let x = 0; x < row; x++) {
      const [left, up, corner] = [x >= parts ? out[y * row + x - parts]! : 0, y > 0 ? out[(y - 1) * row + x]! : 0, x >= parts && y > 0 ? out[(y - 1) * row + x - parts]! : 0];
      const guess = left + up - corner;
      const [a, b, c] = [Math.abs(guess - left), Math.abs(guess - up), Math.abs(guess - corner)];
      const add = [0, left, up, (left + up) >> 1, a <= b && a <= c ? left : b <= c ? up : corner][filter]!;
      out[y * row + x] = raw[y * (row + 1) + 1 + x]! + add;
    }
  }
  const pixels = new Uint8Array(width * height * 3);
  for (let i = 0; i < width * height; i++) pixels.set(kind === 3 ? palette.subarray(out[i]! * 3, out[i]! * 3 + 3) : out.subarray(i * parts, i * parts + 3), i * 3);
  return { width, height, pixels };
}

type Matrix = number[];
const IDENTITY: Matrix = [1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1];
const times = (a: Matrix, b: Matrix): Matrix => IDENTITY.map((_, i) => [0, 1, 2, 3].reduce((sum, k) => sum + a[k * 4 + (i % 4)]! * b[Math.floor(i / 4) * 4 + k]!, 0));
function matrixOf(node: Node): Matrix {
  if (node.matrix) return node.matrix;
  const [x, y, z, w] = node.rotation ?? [0, 0, 0, 1];
  const [a, b, c] = node.scale ?? [1, 1, 1];
  const [tx, ty, tz] = node.translation ?? [0, 0, 0];
  return [
    (1 - 2 * (y! * y! + z! * z!)) * a!, 2 * (x! * y! + z! * w!) * a!, 2 * (x! * z! - y! * w!) * a!, 0,
    2 * (x! * y! - z! * w!) * b!, (1 - 2 * (x! * x! + z! * z!)) * b!, 2 * (y! * z! + x! * w!) * b!, 0,
    2 * (x! * z! + y! * w!) * c!, 2 * (y! * z! - x! * w!) * c!, (1 - 2 * (x! * x! + y! * y!)) * c!, 0,
    tx!, ty!, tz!, 1,
  ];
}

/** 1 for the glass in the buildings, which is bright blue. Frames are a bluish gray and doors a bluish green, and those must not light up. 0.5 for plain walls, on which the view draws rows of windows (see surface.ts). */
function shines(name: string, [r, g, b]: readonly number[], normalY: number) {
  if (/^block/.test(name)) return Math.abs(normalY) < 0.3 ? 0.5 : 0;
  return /^(shop|tower|home)/.test(name) && b! > r! * 1.2 && b! > 0.8 && normalY < 0.5 ? 1 : 0;
}

/** What takes the color of the instance: leaves, grass and stone. The packs with plain colors have names for them. */
const TINTED = /^(leafs|stone|dirt)/;
/** One set of colors for everything that grows or is made of wood, in every world. */
const OURS: Record<string, number> = {
  woodBark: 0x7d5a40, woodBarkDark: 0x624633, woodInner: 0xd8bb8c, wood: 0xa67a50, woodDark: 0x83593b, grass: 0x6f9c48, corn: 0xe9b440, colorRed: 0xc8443c,
};
const light = (hex: number) => [hex >> 16, (hex >> 8) & 255, hex & 255].map((value) => linear(value / 255));

/** A GLB as shapes: "" is the whole model, and with `wheels` each wheel is one more. */
function readGlb(file: string, name: string, source: Source): Map<string, Shape> {
  const bytes = readFileSync(file);
  const long = bytes.readUInt32LE(12);
  const json = JSON.parse(bytes.toString("utf8", 20, 20 + long));
  const body = bytes.subarray(20 + long + 8);
  const read = (which: number) => {
    const one = json.accessors[which];
    const view = json.bufferViews[one.bufferView];
    const parts = { SCALAR: 1, VEC2: 2, VEC3: 3, VEC4: 4 }[one.type as string]!;
    const [size, get] = ({ 5126: [4, "readFloatLE"], 5125: [4, "readUInt32LE"], 5123: [2, "readUInt16LE"], 5121: [1, "readUInt8"] } as const)[one.componentType as 5126]!;
    const step = view.byteStride ?? size * parts;
    const start = (view.byteOffset ?? 0) + (one.byteOffset ?? 0);
    return Array.from({ length: one.count * parts }, (_, i) => body[get](start + Math.floor(i / parts) * step + (i % parts) * size));
  };
  const pictures: Picture[] = (json.images ?? []).map((image: { uri: string }) => readPng(join(dirname(file), decodeURIComponent(image.uri))));
  const shapes = new Map([["", newShape()]]);
  const walk = (which: number, above: Matrix) => {
    const node: Node = json.nodes[which];
    if (source.without?.includes(node.name ?? "")) return;
    const at = times(above, matrixOf(node));
    const isWheel = source.wheels && /^wheel/.test(node.name ?? "");
    const key = isWheel ? node.name! : "";
    if (!shapes.has(key)) shapes.set(key, newShape());
    if (node.mesh !== undefined) for (const one of json.meshes[node.mesh].primitives) add(shapes.get(key)!, one, at);
    for (const child of node.children ?? []) walk(child, at);
  };
  const add = (into: Shape, one: { attributes: Record<string, number>; indices: number; material: number }, at: Matrix) => {
    const [positions, normals] = [read(one.attributes.POSITION!), read(one.attributes.NORMAL!)];
    const uvs = one.attributes.TEXCOORD_0 === undefined ? null : read(one.attributes.TEXCOORD_0);
    const plain = json.materials[one.material].pbrMetallicRoughness ?? {};
    // These packs wrote the colors as they look, and not as light.
    const isTinted = /^(tree|stone|plant)/.test(source.file) && TINTED.test(json.materials[one.material].name);
    const ours = source.pack === "nature" ? OURS[json.materials[one.material].name] : undefined;
    const factor: number[] = isTinted ? [1, 1, 1] : ours !== undefined ? light(ours) : (plain.baseColorFactor ?? [1, 1, 1]).map(plain.baseColorTexture ? Number : linear);
    const picture = plain.baseColorTexture ? pictures[json.textures[plain.baseColorTexture.index].source]! : null;
    const first = into.positions.length / 3;
    for (let i = 0; i < positions.length; i += 3) {
      const [x, y, z] = positions.slice(i, i + 3) as [number, number, number];
      const [nx, ny, nz] = normals.slice(i, i + 3) as [number, number, number];
      const n = [0, 1, 2].map((k) => at[k]! * nx + at[4 + k]! * ny + at[8 + k]! * nz);
      const length = Math.hypot(...n) || 1;
      into.positions.push(...[0, 1, 2].map((k) => at[k]! * x + at[4 + k]! * y + at[8 + k]! * z + at[12 + k]!));
      into.normals.push(...n.map((value) => value / length));
      let color = factor.slice(0, 3);
      if (picture && uvs) {
        const [u, v] = [uvs[(i / 3) * 2]!, uvs[(i / 3) * 2 + 1]!];
        const [px, py] = [Math.min(picture.width - 1, Math.floor((u - Math.floor(u)) * picture.width)), Math.min(picture.height - 1, Math.floor((v - Math.floor(v)) * picture.height))];
        color = color.map((value, k) => value * linear(picture.pixels[(py * picture.width + px) * 3 + k]! / 255));
      }
      into.colors.push(...color);
      if (isTinted) color = color.map((value) => value * (0.6 + 0.4 * Math.max(0, n[1]! / length)));
      into.glow.push(shines(name, color.map((value) => Math.sqrt(value)), n[1]! / length));
    }
    into.index.push(...read(one.indices).map((value) => value + first));
  };
  for (const root of json.scenes[json.scene ?? 0].nodes) walk(root, IDENTITY);
  return shapes;
}

/** OBJ with one color for each material, as in the farm pack. */
function readObj(file: string): Map<string, Shape> {
  const colors = new Map<string, number[]>();
  let material = "";
  for (const line of readFileSync(file.replace(/obj$/i, "mtl"), "utf8").split("\n")) {
    const [word, ...rest] = line.trim().split(/\s+/);
    if (word === "newmtl") material = rest[0]!;
    // Blender wrote 80% of the color.
    if (word === "Kd") colors.set(material, rest.map((value) => Math.min(1, Number(value) / 0.8)));
  }
  const [points, normals]: [number[][], number[][]] = [[], []];
  const shape = newShape();
  for (const line of readFileSync(file, "utf8").split("\n")) {
    const [word, ...rest] = line.trim().split(/\s+/);
    if (word === "v") points.push(rest.map(Number));
    if (word === "vn") normals.push(rest.map(Number));
    if (word === "usemtl") material = rest[0]!;
    if (word !== "f") continue;
    const first = shape.positions.length / 3;
    for (const corner of rest) {
      const [p, , n] = corner.split("/").map(Number);
      shape.positions.push(...points[p! - 1]!);
      shape.normals.push(...normals[n! - 1]!);
      shape.colors.push(...colors.get(material)!);
      shape.glow.push(0);
    }
    for (let i = 1; i < rest.length - 1; i++) shape.index.push(first, first + i, first + i + 1);
  }
  return new Map([["", shape]]);
}

/** Turns, scales and centers all shapes of a model together: it stands on y = 0. */
function fit(shapes: Map<string, Shape>, { size, by = "ground", turns = 0 }: Source) {
  const all = [...shapes.values()];
  for (const { positions, normals } of all) {
    for (const list of [positions, normals]) {
      for (let i = 0; i < list.length; i += 3) for (let turn = 0; turn < turns; turn++) [list[i], list[i + 2]] = [list[i + 2]!, -list[i]!];
    }
  }
  const [low, high] = [[Infinity, Infinity, Infinity], [-Infinity, -Infinity, -Infinity]];
  for (const { positions } of all) positions.forEach((value, i) => ([low[i % 3], high[i % 3]] = [Math.min(low[i % 3]!, value), Math.max(high[i % 3]!, value)]));
  const sides = high.map((value, k) => value - low[k]!);
  const scale = size / (by === "height" ? sides[1]! : Math.max(sides[0]!, sides[2]!));
  const middle = [(low[0]! + high[0]!) / 2, low[1]!, (low[2]! + high[2]!) / 2];
  for (const shape of all) shape.positions = shape.positions.map((value, i) => (value - middle[i % 3]!) * scale);
  return sides.map((value) => value * scale);
}

/** Works out what the corners say about light: which pane or window they belong to, and how much the shape covers them. */
function bake(shape: Shape): Shape {
  const list = (from: number[]) => shape.index.flatMap((i) => from.slice(i * 3, i * 3 + 3));
  const out: Shape = { positions: list(shape.positions), normals: list(shape.normals), colors: list(shape.colors), glow: shape.index.map((i) => shape.glow[i]!), extra: [], index: shape.index.map((_, i) => i) };
  const is = (value: number) => (t: number) => [0, 1, 2].some((k) => out.glow[t * 3 + k] === value);
  // One number for each pane, so it is lit as a whole.
  const panes = islands(out.positions, is(1));
  const windows = windowsOf(out.positions, is(0.5));
  let high = 0;
  for (let i = 1; i < out.positions.length; i += 3) high = Math.max(high, out.positions[i]!);
  const shut = occlusion(out.positions, out.normals, Math.min(3, Math.max(0.4, high * 0.3)), 32);
  for (let i = 0; i < out.glow.length; i++) {
    const pane = panes[Math.floor(i / 3)]!;
    if (pane >= 0) out.glow[i] = 1;
    const isWall = out.glow[i] === 0.5;
    out.extra.push(Math.round(out.glow[i]! * 255), isWall ? Math.round(windows[i * 2 + 1]! * PARTS) : pane >= 0 ? (pane * 97 + 13) % 256 : 0, Math.round(shut[i]! * 255), isWall ? Math.round(windows[i * 2]! * PARTS) : 0);
  }
  return out;
}

/** The same corner only once. */
function joined(shape: Shape): Shape {
  const out = newShape();
  const seen = new Map<string, number>();
  for (const i of shape.index) {
    const of = (list: number[], digits: number) => list.slice(i * 3, i * 3 + 3).map((value) => value.toFixed(digits)).join();
    const key = `${of(shape.positions, 3)}|${of(shape.normals, 2)}|${of(shape.colors, 3)}|${shape.extra[i * 4]},${shape.extra[i * 4 + 1]},${shape.extra[i * 4 + 2]! >> 2},${shape.extra[i * 4 + 3]}`;
    let at = seen.get(key);
    if (at === undefined) {
      seen.set(key, (at = out.glow.length));
      for (const list of ["positions", "normals", "colors"] as const) out[list].push(...shape[list].slice(i * 3, i * 3 + 3));
      out.glow.push(shape.glow[i]!);
      out.extra.push(...shape.extra.slice(i * 4, i * 4 + 4));
    }
    out.index.push(at);
  }
  return out;
}

const find = (folder: string, file: string): string | null => {
  for (const one of readdirSync(folder, { withFileTypes: true })) {
    const path = join(folder, one.name);
    if (one.isDirectory()) {
      const found = find(path, file);
      if (found) return found;
    } else if (basename(path) === file) return path;
  }
  return null;
};

const [accessors, bufferViews, meshes, nodes]: [object[], object[], object[], object[]] = [[], [], [], []];
const chunks: Buffer[] = [];
let length = 0;
function put(data: Buffer, more: object, accessor: object) {
  bufferViews.push({ buffer: 0, byteOffset: length, byteLength: data.length, ...more });
  accessors.push({ bufferView: bufferViews.length - 1, ...accessor });
  const padded = Buffer.concat([data, Buffer.alloc((4 - (data.length % 4)) % 4)]);
  chunks.push(padded);
  length += padded.length;
  return accessors.length - 1;
}
const rounded = (value: number, most: number) => Math.round(Math.min(1, Math.max(-1, value)) * most);

for (const [name, source] of Object.entries(MODELS)) {
  const [glb, obj] = [`${source.file}.glb`, `${source.file}.obj`].map((file) => find(join(packs, source.pack), file));
  const shapes = glb ? readGlb(glb, name, source) : obj ? readObj(obj) : null;
  if (!shapes) throw new Error(`No ${source.file} in ${source.pack}`);
  const sides = fit(shapes, source);
  let triangles = 0;
  for (const [part, raw] of shapes) {
    const shape = joined(bake(raw));
    const count = shape.glow.length;
    if (count > 65535) throw new Error(`${name} is too large`);
    triangles += shape.index.length / 3;
    const [colors, normals] = [Buffer.alloc(count * 8), Buffer.alloc(count * 4)];
    for (let i = 0; i < count; i++) {
      for (let k = 0; k < 3; k++) {
        colors.writeUInt16LE(rounded(shape.colors[i * 3 + k]!, 65535), i * 8 + k * 2);
        normals.writeInt8(rounded(shape.normals[i * 3 + k]!, 127), i * 4 + k);
      }
      colors.writeUInt16LE(65535, i * 8 + 6);
    }
    const ends = (pick: (...all: number[]) => number) => [0, 1, 2].map((k) => shape.positions.filter((_, i) => i % 3 === k).reduce((a, b) => pick(a, Math.fround(b)), pick === Math.min ? Infinity : -Infinity));
    const corners = { target: 34962 };
    const attributes = {
      POSITION: put(Buffer.from(new Float32Array(shape.positions).buffer), corners, { componentType: 5126, count, type: "VEC3", min: ends(Math.min), max: ends(Math.max) }),
      NORMAL: put(normals, { ...corners, byteStride: 4 }, { componentType: 5120, normalized: true, count, type: "VEC3" }),
      COLOR_0: put(colors, { ...corners, byteStride: 8 }, { componentType: 5123, normalized: true, count, type: "VEC4" }),
      _EXTRA: put(Buffer.from(shape.extra), { ...corners, byteStride: 4 }, { componentType: 5121, normalized: true, count, type: "VEC4" }),
    };
    const indices = put(Buffer.from(new Uint16Array(shape.index).buffer), { target: 34963 }, { componentType: 5123, count: shape.index.length, type: "SCALAR" });
    const full = part ? `${name}/${part}` : name;
    meshes.push({ name: full, primitives: [{ attributes, indices }] });
    nodes.push({ name: full, mesh: meshes.length - 1 });
  }
  console.log(name.padEnd(14), String(triangles).padStart(5), "triangles,", sides.map((value) => value.toFixed(1)).join(" x "), "m", [...shapes.keys()].filter(Boolean).join(" "));
}

const json = Buffer.from(JSON.stringify({
  asset: { version: "2.0", generator: "world/tools/make-models.ts" }, extensionsUsed: ["KHR_mesh_quantization"], extensionsRequired: ["KHR_mesh_quantization"],
  scene: 0, scenes: [{ nodes: nodes.map((_, i) => i) }], nodes, meshes, accessors, bufferViews, buffers: [{ byteLength: length }],
}));
const text = Buffer.concat([json, Buffer.alloc((4 - (json.length % 4)) % 4, " ")]);
const words = (...values: number[]) => Buffer.from(new Uint32Array(values).buffer);
const out = Buffer.concat([words(0x46546c67, 2, 28 + text.length + length, text.length, 0x4e4f534a), text, words(length, 0x004e4942), ...chunks]);
writeFileSync(new URL("../models/models.glb", import.meta.url), out);
console.log(`${Object.keys(MODELS).length} models, ${(out.length / 1e6).toFixed(2)} MB`);
