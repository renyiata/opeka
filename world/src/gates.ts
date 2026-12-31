import * as THREE from "three";
import { mergeGeometries } from "three/examples/jsm/utils/BufferGeometryUtils.js";
import { type Air, inAir } from "./air.ts";

/** Merges all boxes of a material into one mesh, and so into one draw call. */
function meshes(parts: Map<THREE.Material, THREE.BufferGeometry[]>, air: Air) {
  const group = new THREE.Group();
  for (const [material, boxes] of parts) if (boxes.length > 0) group.add(new THREE.Mesh(mergeGeometries(boxes)!, inAir(material, air)));
  return group;
}

/** Three bright arrows on the track. */
export function boost(air: Air) {
  const arrows: THREE.BufferGeometry[] = [];
  for (let i = 0; i < 3; i++) for (const side of [-1, 1]) arrows.push(new THREE.BoxGeometry(2.1, 0.03, 0.55).rotateY(side * -0.7).translate(side * 0.78, 0.09, 1.9 - i * 1.9));
  return meshes(new Map<THREE.Material, THREE.BufferGeometry[]>([
    [new THREE.MeshLambertMaterial({ color: 0x3a3560 }), [new THREE.BoxGeometry(4.4, 0.05, 6.4).translate(0, 0.05, 0)]],
    [new THREE.MeshBasicMaterial({ color: 0xffc62e }), arrows],
  ]), air);
}

/** Two posts with a banner over the road and a line across it. The finish has a checkered pattern (VIEW-7). */
export function gate(color: number, checkered: boolean, air: Air) {
  const [plain, dark]: [THREE.BufferGeometry[], THREE.BufferGeometry[]] = [[], []];
  const box = (w: number, h: number, d: number, x: number, y: number, z: number) => new THREE.BoxGeometry(w, h, d).translate(x, y, z);
  for (const side of [-5.2, 5.2]) plain.push(box(0.3, 6.4, 0.3, side, 3.2, 0));
  const [columns, rows] = checkered ? [16, 2] : [1, 1];
  for (let x = 0; x < columns; x++) {
    for (let y = 0; y < rows; y++) {
      const into = (x + y) % 2 === 0 ? plain : dark;
      const width = 10.4 / columns;
      const middle = -5.2 + (x + 0.5) * width;
      into.push(box(width, 1.3 / rows, 0.2, middle, 5.4 + (y + 0.5) * (1.3 / rows), 0));
      if (Math.abs(middle) < 4 || !checkered) into.push(box(Math.min(width, 8), 0.03, 0.9 / rows, checkered ? middle : 0, 0.04, (y - (rows - 1) / 2) * (0.9 / rows)));
    }
  }
  return meshes(new Map<THREE.Material, THREE.BufferGeometry[]>([
    [new THREE.MeshLambertMaterial({ color, emissive: color, emissiveIntensity: 0.25 }), plain], [new THREE.MeshLambertMaterial({ color: 0x17171a }), dark],
  ]), air);
}
