import * as THREE from "three";
import { type Ground, groundAt, HALF_ROAD_M, phaseOf, riseAt, shoreAt } from "./land.ts";
import type { ThemeName } from "./messages.ts";
import { makePlants } from "./plants.ts";
import { mulberry } from "./random.ts";
import { CELL_M, ease, newPlace, type Place, type Road } from "./road.ts";
import { foamTexture, landTexture, ROAD_PICTURE_M, roadTexture } from "./textures.ts";
import { type PlantName, SCENERY, type Scenery } from "./themes.ts";

export const CHUNK_M = 100;
const ROWS = CHUNK_M / CELL_M + 1;
/** Vertices from left to right, closer together near the road. The bends are wide enough that the outer ones never cross. */
const ACROSS = [
  -125, -108, -92, -78, -66, -55, -45, -36, -28, -21, -15, -10.5, -7.5, -5.4, -HALF_ROAD_M,
  HALF_ROAD_M, 5.4, 7.5, 10.5, 15, 21, 28, 36, 45, 55, 66, 78, 92, 108, 125,
];
const LAND_PICTURE_M = 25;
const RAIL_M = 5;
const RAILS = CHUNK_M / RAIL_M;
/** Across the edge of the water: where the foam begins and ends, seen from the shore line. */
const FOAM = [-9, 5];
const PLANTS = Object.keys(makeCounts()) as PlantName[];

/** The most of each plant in any scenery, so every chunk has room for them. */
function makeCounts(): Partial<Record<PlantName, number>> {
  const most: Partial<Record<PlantName, number>> = {};
  for (const theme of Object.values(SCENERY)) {
    for (const scenery of theme) {
      const here: Partial<Record<PlantName, number>> = {};
      for (const { plant, count } of scenery.plants) here[plant] = (here[plant] ?? 0) + count;
      for (const [plant, count] of Object.entries(here) as [PlantName, number][]) most[plant] = Math.max(most[plant] ?? 0, count);
    }
  }
  return most;
}

/** What all chunks share. */
export interface Shapes {
  road: THREE.Material;
  land: THREE.Material;
  foam: THREE.MeshBasicMaterial;
  plants: Record<PlantName, THREE.BufferGeometry>;
  /** Grass and leaves are seen from both sides. */
  plant: THREE.Material;
  rails: Record<ThemeName, THREE.BufferGeometry>;
  rail: Record<ThemeName, THREE.Material>;
}

export function makeShapes(): Shapes {
  return {
    road: new THREE.MeshLambertMaterial({ map: roadTexture() }),
    land: new THREE.MeshLambertMaterial({ map: landTexture(), vertexColors: true }),
    foam: new THREE.MeshBasicMaterial({ map: foamTexture(), transparent: true, depthWrite: false, opacity: 0.9 }),
    plants: makePlants(),
    plant: new THREE.MeshLambertMaterial({ vertexColors: true, side: THREE.DoubleSide }),
    rails: { mountain: rail(0.72, 0.3, 0.06, 0.1), coast: rail(0.62, 0.34, 0.24, 0.3) },
    rail: { mountain: new THREE.MeshLambertMaterial({ color: 0xd9d8d3 }), coast: new THREE.MeshLambertMaterial({ color: 0xf3e6cf }) },
  };
}

/** One piece of a guard rail or of a low wall: a beam and its post. */
function rail(height: number, tall: number, thick: number, post: number) {
  const beam = new THREE.BoxGeometry(thick, tall, RAIL_M + 0.15).translate(0, height - tall / 2, -RAIL_M / 2);
  const foot = new THREE.BoxGeometry(post, height, post * 1.4).translate(0, height / 2 - 0.1, 0);
  const [a, b] = [beam.toNonIndexed(), foot.toNonIndexed()];
  const both = new THREE.BufferGeometry();
  for (const name of ["position", "normal"]) {
    both.setAttribute(name, new THREE.Float32BufferAttribute([...a.getAttribute(name).array, ...b.getAttribute(name).array], 3));
  }
  return both;
}

/** Where a plant stands. Kept, so that a road that blends into another only moves them up and down (VIEW-9). */
interface Standing {
  m: number;
  side: number;
  size: number;
  turn: number;
  sink: number;
  ground: Ground;
}

const matrix = new THREE.Matrix4();
const turn = new THREE.Quaternion();
const angles = new THREE.Euler(0, 0, 0, "YXZ");
const spot = new THREE.Vector3();
const scale = new THREE.Vector3();
const color = new THREE.Color();
const other = new THREE.Color();
const place = newPlace();
const [GRAVEL, SAND, WET, SNOW] = [0x8f887c, 0xecd3a0, 0xb99a6c, 0xf2f5f8].map((hex) => new THREE.Color(hex)) as [THREE.Color, THREE.Color, THREE.Color, THREE.Color];

/** 100 m of road with the land beside it. Moved ahead and filled again once the vehicle has passed it. */
export class Chunk {
  readonly group = new THREE.Group();
  index = Number.NaN;
  scenery = 0;
  /** Where the group belongs, in the meters of the road. */
  readonly origin = newPlace();
  private theme: ThemeName = "mountain";
  private phase = 0;
  private casts = true;
  private readonly road: THREE.BufferGeometry;
  private readonly land: THREE.BufferGeometry;
  private readonly foam: THREE.Mesh<THREE.BufferGeometry, THREE.Material>;
  private readonly rails: THREE.InstancedMesh;
  private readonly plants = new Map<PlantName, THREE.InstancedMesh>();
  private readonly standing = new Map<PlantName, Standing[]>();
  private readonly shapes: Shapes;
  private railing: { m: number; side: number }[] = [];
  /** With a row before and one after it, for the light on the first and the last. */
  private readonly heights = new Float32Array((ROWS + 2) * ACROSS.length);
  private grounds: Ground[] = [];

  constructor(shapes: Shapes) {
    this.shapes = shapes;
    this.road = strip(2, []);
    this.land = strip(ACROSS.length, [ACROSS.indexOf(-HALF_ROAD_M)]);
    this.land.setAttribute("color", new THREE.BufferAttribute(new Float32Array(ROWS * ACROSS.length * 3), 3));
    pictures(this.road, [0, 1], ROAD_PICTURE_M);
    pictures(this.land, ACROSS.map((side) => side / LAND_PICTURE_M), LAND_PICTURE_M);
    this.foam = new THREE.Mesh(strip(FOAM.length, []), shapes.foam);
    pictures(this.foam.geometry, [0, 1], LAND_PICTURE_M);
    this.foam.renderOrder = 1;

    const counts = makeCounts();
    for (const name of PLANTS) {
      const mesh = new THREE.InstancedMesh(shapes.plants[name], shapes.plant, counts[name]!);
      mesh.castShadow = name !== "grass" && name !== "flower";
      this.plants.set(name, mesh);
      this.standing.set(name, []);
    }
    this.rails = new THREE.InstancedMesh(shapes.rails.mountain, shapes.rail.mountain, RAILS * 2);
    this.rails.castShadow = true;
    const surfaces = [new THREE.Mesh(this.road, shapes.road), new THREE.Mesh(this.land, shapes.land)];
    for (const mesh of surfaces) mesh.receiveShadow = true;
    const all = [...surfaces, this.foam, this.rails, ...this.plants.values()];
    // The whole chunk is hidden by distance, so its parts need no check of their own.
    for (const mesh of all) mesh.frustumCulled = false;
    this.group.add(...all);
  }

  /** Grass is the first thing to go (VIEW-14). */
  showGrass(on: boolean) {
    for (const name of ["grass", "flower"] as const) this.plants.get(name)!.visible = on && this.plants.get(name)!.count > 0;
  }

  castShadows(on: boolean) {
    if (this.casts === on) return;
    this.casts = on;
    this.rails.castShadow = on;
    for (const [name, mesh] of this.plants) mesh.castShadow = on && name !== "grass" && name !== "flower";
  }

  /** `before` is the scenery of the chunk before it, so the color of the land changes gradually. */
  fill(index: number, road: Road, theme: ThemeName, seed: number, scenery: number, before: number) {
    this.index = index;
    this.scenery = scenery;
    this.theme = theme;
    this.phase = phaseOf(seed);
    this.foam.visible = theme === "coast";
    this.rails.geometry = this.shapes.rails[theme];
    this.rails.material = this.shapes.rail[theme];
    this.choosePlants(seed, SCENERY[theme][scenery]!);
    this.chooseRails();
    this.grounds = [];
    for (let row = -1; row <= ROWS; row++) for (const side of ACROSS) this.grounds.push(groundAt(theme, index * CHUNK_M + row * CELL_M, side, this.phase));
    this.move(road, SCENERY[theme][scenery]!, SCENERY[theme][before]!, true);
  }

  /** The same land and plants on a road whose height has changed. Called for every picture meanwhile, and at last with `isDone`. */
  settle(road: Road, scenery: number, before: number, isDone: boolean) {
    this.move(road, SCENERY[this.theme][scenery]!, SCENERY[this.theme][before]!, isDone);
  }

  private move(road: Road, scenery: Scenery, before: Scenery, isPainted: boolean) {
    const fromM = this.index * CHUNK_M;
    road.place(fromM, this.origin);
    this.fillStrips(fromM, road, scenery, before, isPainted);
    if (this.theme === "coast") this.fillFoam(fromM, road);
    this.railing.forEach(({ m, side }, i) => {
      road.place(m, place);
      this.put(this.rails, i, place, side * 5, -0.12, 1, 0, Math.atan(place.slope));
    });
    this.rails.count = this.railing.length;
    this.rails.instanceMatrix.needsUpdate = true;
    for (const [name, mesh] of this.plants) {
      const all = this.standing.get(name)!;
      all.forEach(({ m, side, size, turn, sink, ground }, i) => {
        road.place(m, place);
        this.put(mesh, i, place, side, heightOf(ground, place) - place.y - sink * size, size, turn, 0);
      });
      mesh.instanceMatrix.needsUpdate = true;
    }
  }

  private fillStrips(fromM: number, road: Road, scenery: Scenery, before: Scenery, isPainted: boolean) {
    const [roads, roadNormals] = [attribute(this.road, "position"), attribute(this.road, "normal")];
    const [lands, normals, colors] = [attribute(this.land, "position"), attribute(this.land, "normal"), attribute(this.land, "color")];
    const columns = ACROSS.length;
    for (let row = -1; row <= ROWS; row++) {
      const m = fromM + row * CELL_M;
      road.place(m, place);
      for (let i = 0, at = (row + 1) * columns; i < columns; i++, at++) this.heights[at] = heightOf(this.grounds[at]!, place);
    }
    for (let row = 0; row < ROWS; row++) {
      const m = fromM + row * CELL_M;
      road.place(m, place);
      const [dx, dz] = [place.x - this.origin.x, place.z - this.origin.z];
      const [rightX, rightZ] = [Math.cos(place.heading), Math.sin(place.heading)];
      const [aheadX, aheadZ] = [rightZ, -rightX];
      for (let i = 0; i < 2; i++) {
        const side = i === 0 ? -HALF_ROAD_M : HALF_ROAD_M;
        roads.setXYZ(row * 2 + i, dx + rightX * side, place.y - this.origin.y, dz + rightZ * side);
        roadNormals.setXYZ(row * 2 + i, -aheadX * place.slope, 1, -aheadZ * place.slope);
      }
      const newer = row / (ROWS - 1);
      for (let i = 0; i < columns; i++) {
        const side = ACROSS[i]!;
        const cell = (row + 1) * columns + i;
        const y = this.heights[cell]!;
        const [left, right] = [Math.max(0, i - 1), Math.min(columns - 1, i + 1)];
        const slopeAcross = (this.heights[(row + 1) * columns + right]! - this.heights[(row + 1) * columns + left]!) / (ACROSS[right]! - ACROSS[left]!);
        const slopeAhead = (this.heights[cell + columns]! - this.heights[cell - columns]!) / (2 * CELL_M);
        const at = row * columns + i;
        const isEdge = i === 0 || i === columns - 1;
        lands.setXYZ(at, dx + rightX * side, (isEdge ? place.level - 80 : y) - this.origin.y, dz + rightZ * side);
        const [nx, nz] = [-rightX * slopeAcross - aheadX * slopeAhead, -rightZ * slopeAcross - aheadZ * slopeAhead];
        const long = Math.hypot(nx, 1, nz);
        normals.setXYZ(at, nx / long, 1 / long, nz / long);
        if (!isPainted) continue;
        this.paint(m, side, y - place.level, Math.abs(slopeAcross), scenery, before, newer);
        colors.setXYZ(at, color.r, color.g, color.b);
      }
    }
    for (const one of [roads, roadNormals, lands, normals]) one.needsUpdate = true;
    if (isPainted) colors.needsUpdate = true;
  }

  /** Into `color`: gravel beside the road, rock where it is steep, sand by the sea, else grass. */
  private paint(m: number, side: number, above: number, steep: number, scenery: Scenery, before: Scenery, newer: number) {
    const far = Math.abs(side);
    const patch = 0.5 + 0.28 * Math.sin(m * 0.071 + side * 0.19) + 0.22 * Math.sin(m * 0.031 - side * 0.11);
    color.setHex(before.grass).lerp(other.setHex(scenery.grass), newer);
    const bare = before.bare + (scenery.bare - before.bare) * newer;
    const rock = Math.max(ease((steep - 0.42) / 0.35), ease((patch - 1.05 + bare) / 0.25) * Math.min(1, bare * 2.4));
    color.lerp(other.setHex(before.rock).lerp(shade.setHex(scenery.rock), newer), rock);
    if (this.theme === "mountain") {
      // Old snow on the high side of the barest stretches.
      if (bare > 0.3) color.lerp(SNOW, ease((far - 55) / 40) * ease((patch - 0.35) / 0.3) * riseAt(m, side, this.phase) * 0.9);
    } else if (side > 0) {
      color.lerp(SAND, ease((3.4 - above) / 1.6) * (1 - ease((above - 1.6) / 1.5) * rock));
      color.lerp(WET, ease((0.55 - above) / 0.5));
    }
    color.lerp(GRAVEL, 1 - ease((far - 5) / 2.6));
    color.multiplyScalar(0.94 + 0.12 * patch);
  }

  private fillFoam(fromM: number, road: Road) {
    const at = attribute(this.foam.geometry, "position");
    for (let row = 0; row < ROWS; row++) {
      const m = fromM + row * CELL_M;
      road.place(m, place);
      const shore = shoreAt(m, this.phase);
      FOAM.forEach((offset, i) => {
        // From the land to the sea, just above both.
        const side = shore + offset;
        at.setXYZ(
          row * FOAM.length + i, place.x - this.origin.x + Math.cos(place.heading) * side,
          place.level + Math.max(0.06, -offset * 0.065 + 0.05) - this.origin.y, place.z - this.origin.z + Math.sin(place.heading) * side,
        );
      });
    }
    at.needsUpdate = true;
  }

  /** The same for a chunk every time, so Resume finds the same trees (VIEW-13). */
  private choosePlants(seed: number, scenery: Scenery) {
    const random = mulberry(Math.imul(seed ^ 0x51ed27, 31) + this.index * 7919);
    for (const all of this.standing.values()) all.length = 0;
    for (const { plant, count, from, to, size, colors, where } of scenery.plants) {
      const all = this.standing.get(plant)!;
      const mesh = this.plants.get(plant)!;
      for (let i = 0; i < count; i++) {
        const m = (this.index + random()) * CHUNK_M;
        const far = from + (to - from) * random() ** 1.5;
        const isLeft = random() < 0.5;
        const big = size[0] + (size[1] - size[0]) * random();
        const turned = random() * 2 * Math.PI;
        const tint = colors[Math.floor(random() * colors.length)]!;
        const light = 0.88 + 0.24 * random();
        let side = isLeft ? -far : far;
        if (this.theme === "coast") {
          const shore = shoreAt(m, this.phase);
          if (where === "beach") side = shore - far;
          else if (where === "land" && side > shore - 17) side = -far;
        }
        // Houses stand along the road. The rest is turned at random.
        const isHouse = plant === "house" || plant === "chalet";
        mesh.setColorAt(all.length, color.setHex(tint).multiplyScalar(isHouse ? 1 : light));
        all.push({ m, side, size: big, turn: isHouse ? Math.round(turned) * 0.2 : turned, sink: isHouse ? -0.4 : plant === "rock" ? 0.1 : 0.08, ground: groundAt(this.theme, m, side, this.phase) });
      }
    }
    for (const [name, mesh] of this.plants) {
      mesh.count = this.standing.get(name)!.length;
      mesh.visible = mesh.count > 0;
      if (mesh.instanceColor) mesh.instanceColor.needsUpdate = true;
    }
  }

  /** Only where the land goes down beside the road. */
  private chooseRails() {
    this.railing = [];
    for (let i = 0; i < RAILS; i++) {
      const m = this.index * CHUNK_M + i * RAIL_M;
      for (const side of [-1, 1]) {
        const isOpen = this.theme === "coast" ? side > 0 : riseAt(m, side, this.phase) < 0.35;
        if (isOpen) this.railing.push({ m, side });
      }
    }
  }

  private put(mesh: THREE.InstancedMesh, i: number, at: Place, side: number, up: number, size: number, turned: number, tilt: number) {
    angles.set(tilt, turned - at.heading, 0);
    spot.set(at.x - this.origin.x + Math.cos(at.heading) * side, at.y - this.origin.y + up, at.z - this.origin.z + Math.sin(at.heading) * side);
    mesh.setMatrixAt(i, matrix.compose(spot, turn.setFromEuler(angles), scale.setScalar(size)));
  }
}

const shade = new THREE.Color();
const heightOf = (ground: Ground, at: Place) => ground.y * at.y + ground.level * at.level + ground.own;
const attribute = (shape: THREE.BufferGeometry, name: string) => shape.getAttribute(name) as THREE.BufferAttribute;

/** Lays a picture over a strip that repeats every `long` meters. */
function pictures(shape: THREE.BufferGeometry, across: number[], long: number) {
  const at = new Float32Array(ROWS * across.length * 2);
  for (let row = 0; row < ROWS; row++) across.forEach((u, i) => at.set([u, (row * CELL_M) / long], (row * across.length + i) * 2));
  shape.setAttribute("uv", new THREE.BufferAttribute(at, 2));
}

/** Rows of vertices joined to a surface, without the columns in `gaps`. */
function strip(columns: number, gaps: number[]) {
  const geometry = new THREE.BufferGeometry();
  geometry.setAttribute("position", new THREE.BufferAttribute(new Float32Array(ROWS * columns * 3), 3));
  const up = new Float32Array(ROWS * columns * 3);
  for (let i = 1; i < up.length; i += 3) up[i] = 1;
  geometry.setAttribute("normal", new THREE.BufferAttribute(up, 3));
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
