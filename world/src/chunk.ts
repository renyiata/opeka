import * as THREE from "three";
import { mulberry } from "./random.ts";
import { CELL_M, ease, newPlace, type Place, type Road } from "./road.ts";

export const CHUNK_M = 100;
const ROWS = CHUNK_M / CELL_M + 1;
const HALF_ROAD_M = 4;
/** Vertices from left to right. The bends are wide enough that the outer ones never cross. */
const ACROSS = [-125, -105, -75, -48, -28, -14, -6, -HALF_ROAD_M, HALF_ROAD_M, 6, 14, 28, 48, 75, 105, 125];
const DASHES = 8;
const POSTS = 8;
const THINGS = 46;

const LAND = [0x5f8050, 0x8a8a5c, 0x6c9455, 0x7c8a70].map((color) => new THREE.Color(color));
const TOPS = [0x2f5a3c, 0x7b766e, 0x5d8f3e, 0xb9795a].map((color) => new THREE.Color(color));

/** What all chunks share. */
export interface Shapes {
  road: THREE.Material;
  land: THREE.Material;
  dash: THREE.Mesh<THREE.BufferGeometry, THREE.Material>;
  post: THREE.Mesh<THREE.BufferGeometry, THREE.Material>;
  trunk: THREE.Mesh<THREE.BufferGeometry, THREE.Material>;
  /** One for each kind of scenery. */
  tops: THREE.BufferGeometry[];
  top: THREE.Material;
}

export function makeShapes(): Shapes {
  const flat = (color: number, emissive = 0) => new THREE.MeshLambertMaterial({ color, emissive, flatShading: true });
  return {
    road: flat(0x4a4a50),
    land: new THREE.MeshLambertMaterial({ vertexColors: true, flatShading: true }),
    dash: new THREE.Mesh(new THREE.BoxGeometry(0.18, 0.02, 3), flat(0xf2efe6, 0x4a4a48)),
    post: new THREE.Mesh(new THREE.BoxGeometry(0.14, 1, 0.14).translate(0, 0.5, 0), flat(0xffffff, 0x777066)),
    trunk: new THREE.Mesh(new THREE.CylinderGeometry(0.18, 0.26, 1.6, 5).translate(0, 0.8, 0), flat(0x5a4636)),
    tops: [
      new THREE.ConeGeometry(1.7, 5.2, 7).translate(0, 4, 0),
      new THREE.DodecahedronGeometry(1.4).translate(0, 0.5, 0),
      new THREE.IcosahedronGeometry(1.9, 1).translate(0, 3.1, 0),
      new THREE.BoxGeometry(4, 5, 4).translate(0, 2.5, 0),
    ],
    top: flat(0xffffff),
  };
}

const matrix = new THREE.Matrix4();
const turn = new THREE.Quaternion();
const angles = new THREE.Euler(0, 0, 0, "YXZ");
const spot = new THREE.Vector3();
const scale = new THREE.Vector3();
const color = new THREE.Color();
const place = newPlace();

/** 100 m of road with the land beside it. Moved ahead and filled again once the vehicle has passed it. */
export class Chunk {
  readonly group = new THREE.Group();
  index = Number.NaN;
  /** Where the group belongs, in the meters of the road. */
  readonly origin = newPlace();
  private readonly road: THREE.BufferGeometry;
  private readonly land: THREE.BufferGeometry;
  private readonly dashes: THREE.InstancedMesh;
  private readonly posts: THREE.InstancedMesh;
  private readonly trunks: THREE.InstancedMesh;
  private readonly tops: THREE.InstancedMesh;
  private readonly shapes: Shapes;

  constructor(shapes: Shapes) {
    this.shapes = shapes;
    this.road = strip(2, []);
    this.land = strip(ACROSS.length, [ACROSS.indexOf(-HALF_ROAD_M)]);
    this.land.setAttribute("color", new THREE.BufferAttribute(new Float32Array(ROWS * ACROSS.length * 3), 3));
    const many = (geometry: THREE.BufferGeometry, material: THREE.Material, count: number) => {
      const mesh = new THREE.InstancedMesh(geometry, material, count);
      // The whole chunk is hidden by distance, so its instances need no check of their own.
      mesh.frustumCulled = false;
      return mesh;
    };
    this.dashes = many(shapes.dash.geometry, shapes.dash.material, DASHES);
    this.posts = many(shapes.post.geometry, shapes.post.material, POSTS);
    this.trunks = many(shapes.trunk.geometry, shapes.trunk.material, THINGS);
    this.tops = many(shapes.tops[0]!, shapes.top, THINGS);
    const meshes = [new THREE.Mesh(this.road, shapes.road), new THREE.Mesh(this.land, shapes.land)];
    for (const mesh of meshes) mesh.frustumCulled = false;
    this.group.add(...meshes, this.dashes, this.posts, this.trunks, this.tops);
  }

  /** `before` is the scenery of the chunk before it, so the color of the land changes gradually. */
  fill(index: number, road: Road, seed: number, scenery: number, before: number) {
    this.index = index;
    const fromM = index * CHUNK_M;
    road.place(fromM, this.origin);
    this.fillStrips(fromM, road, scenery, before);
    for (let i = 0; i < DASHES; i++) this.put(this.dashes, i, road.place(fromM + (i + 0.5) * (CHUNK_M / DASHES), place), 0, 0.02, 1, true);
    for (let i = 0; i < POSTS; i++) {
      const side = i % 2 === 0 ? -1 : 1;
      this.put(this.posts, i, road.place(fromM + Math.floor(i / 2) * (CHUNK_M / (POSTS / 2)), place), side * (HALF_ROAD_M + 0.9), -0.05, 1, false);
    }
    this.fillThings(fromM, road, seed, scenery);
    for (const mesh of [this.dashes, this.posts, this.trunks, this.tops]) mesh.instanceMatrix.needsUpdate = true;
  }

  private fillStrips(fromM: number, road: Road, scenery: number, before: number) {
    const roads = this.road.getAttribute("position") as THREE.BufferAttribute;
    const lands = this.land.getAttribute("position") as THREE.BufferAttribute;
    const colors = this.land.getAttribute("color") as THREE.BufferAttribute;
    for (let row = 0; row < ROWS; row++) {
      const m = fromM + row * CELL_M;
      road.place(m, place);
      const [dx, dz] = [place.x - this.origin.x, place.z - this.origin.z];
      const [rightX, rightZ] = [Math.cos(place.heading), Math.sin(place.heading)];
      for (let i = 0; i < 2; i++) {
        const side = i === 0 ? -HALF_ROAD_M : HALF_ROAD_M;
        roads.setXYZ(row * 2 + i, dx + rightX * side, place.y - this.origin.y, dz + rightZ * side);
      }
      ACROSS.forEach((side, i) => {
        const isEdge = i === 0 || i === ACROSS.length - 1;
        const y = isEdge ? place.level - 80 : landHeight(place, m, side);
        const at = row * ACROSS.length + i;
        lands.setXYZ(at, dx + rightX * side, y - this.origin.y, dz + rightZ * side);
        color.lerpColors(LAND[before]!, LAND[scenery]!, row / (ROWS - 1)).multiplyScalar(0.92 + 0.1 * Math.sin(m * 0.13 + side * 0.31));
        colors.setXYZ(at, color.r, color.g, color.b);
      });
    }
    roads.needsUpdate = lands.needsUpdate = colors.needsUpdate = true;
    // Normals come from flat shading.
  }

  /** The same for a chunk every time, so Resume finds the same trees (VIEW-13). */
  private fillThings(fromM: number, road: Road, seed: number, scenery: number) {
    const random = mulberry(Math.imul(seed ^ 0x51ed27, 31) + this.index * 7919);
    this.tops.geometry = this.shapes.tops[scenery]!;
    const count = [THINGS, 16, 26, 12][scenery]!;
    const hasTrunk = scenery === 0 || scenery === 2;
    for (let i = 0; i < count; i++) {
      const m = fromM + random() * CHUNK_M;
      const side = (random() < 0.5 ? -1 : 1) * (10 + 85 * random() ** 1.6 + (scenery === 3 ? 6 : 0));
      const size = 0.7 + random() * 0.9;
      road.place(m, place);
      const y = landHeight(place, m, side) - place.y - 0.2;
      this.put(this.tops, i, place, side, y, size, false);
      if (hasTrunk) this.put(this.trunks, i, place, side, y, size, false);
      this.tops.setColorAt(i, color.copy(TOPS[scenery]!).multiplyScalar(0.8 + 0.4 * random()));
    }
    this.tops.count = count;
    this.trunks.count = hasTrunk ? count : 0;
    if (this.tops.instanceColor) this.tops.instanceColor.needsUpdate = true;
  }

  private put(mesh: THREE.InstancedMesh, i: number, at: Place, side: number, up: number, size: number, tilts: boolean) {
    angles.set(tilts ? Math.atan(at.slope) : 0, -at.heading, 0);
    spot.set(at.x - this.origin.x + Math.cos(at.heading) * side, at.y - this.origin.y + up, at.z - this.origin.z + Math.sin(at.heading) * side);
    mesh.setMatrixAt(i, matrix.compose(spot, turn.setFromEuler(angles), scale.setScalar(size)));
  }
}

/** Level beside the road, then down to the land far away, with bumps that the road doesn't have. */
function landHeight(at: Place, m: number, side: number) {
  const far = Math.abs(side);
  const away = ease((far - 8) / 90);
  const bumps = away * (1 - away) * 4 * (2.2 * Math.sin(m * 0.021 + side * 0.05) + 1.4 * Math.sin(m * 0.047 - side * 0.08));
  return at.y - (far > HALF_ROAD_M ? 0.12 : 0.02) + (at.level - at.y) * away + bumps;
}

/** Rows of vertices joined to a surface, without the columns in `gaps`. */
function strip(columns: number, gaps: number[]) {
  const geometry = new THREE.BufferGeometry();
  geometry.setAttribute("position", new THREE.BufferAttribute(new Float32Array(ROWS * columns * 3), 3));
  // Flat shading ignores it, but three.js wants one.
  geometry.setAttribute("normal", new THREE.BufferAttribute(new Float32Array(ROWS * columns * 3).fill(1), 3));
  const index: number[] = [];
  for (let row = 0; row < ROWS - 1; row++) {
    for (let i = 0; i < columns - 1; i++) {
      if (gaps.includes(i)) continue;
      const a = row * columns + i;
      const b = a + columns;
      index.push(a, a + 1, b, a + 1, b + 1, b);
    }
  }
  geometry.setIndex(index);
  return geometry;
}
