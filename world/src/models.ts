import * as THREE from "three";

export type Models = ReadonlyMap<string, THREE.BufferGeometry>;

const JSON_START = 20;
const PARTS: Record<string, number> = { SCALAR: 1, VEC3: 3, VEC4: 4 };
const NAMES: Record<string, string> = { POSITION: "position", NORMAL: "normal", COLOR_0: "color", _EXTRA: "extra" };

/**
 * The shapes in models/models.glb by their names. It reads only what tools/make-models.ts writes: one mesh for each
 * name, with its colors in the corners. Everything else of the format isn't needed, so there is no large loader here.
 */
export function readModels(data: ArrayBuffer): Models {
  const long = new DataView(data).getUint32(12, true);
  const json = JSON.parse(new TextDecoder().decode(new Uint8Array(data, JSON_START, long)));
  const start = JSON_START + long + 8;
  const read = (which: number) => {
    const { bufferView, componentType, count, type, normalized = false } = json.accessors[which];
    const { byteOffset, byteStride } = json.bufferViews[bufferView];
    const Kind = ({ 5126: Float32Array, 5123: Uint16Array, 5121: Uint8Array, 5120: Int8Array } as const)[componentType as 5126]!;
    // Corners are filled up to 4 bytes, and the rest is never read.
    const step = byteStride ? byteStride / Kind.BYTES_PER_ELEMENT : PARTS[type]!;
    const values = new Kind(data, start + byteOffset, count * step);
    if (step === PARTS[type]) return new THREE.BufferAttribute(values, step, normalized);
    return new THREE.InterleavedBufferAttribute(new THREE.InterleavedBuffer(values, step), PARTS[type]!, 0, normalized);
  };
  const models = new Map<string, THREE.BufferGeometry>();
  for (const { name, primitives } of json.meshes) {
    const shape = new THREE.BufferGeometry();
    for (const [key, which] of Object.entries(primitives[0].attributes)) shape.setAttribute(NAMES[key]!, read(which as number));
    shape.setIndex(read(primitives[0].indices) as THREE.BufferAttribute);
    models.set(name, shape);
  }
  return models;
}
