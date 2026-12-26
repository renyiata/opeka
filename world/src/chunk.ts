import * as THREE from "three";
import { DECK_BELOW_M, DECKS, type Ground, groundAt, HALF_ROAD_M, phaseOf, riseAt, shoreAt } from "./land.ts";
import type { ThemeName } from "./messages.ts";
import type { Models } from "./models.ts";
import { makePlants } from "./plants.ts";
import { mulberry } from "./random.ts";
import { CELL_M, ease, newPlace, type Place, type Road } from "./road.ts";
import { newSurroundings, standingMaterial, type Surroundings, swayingMaterial, weathered } from "./surface.ts";
import { deckTexture, foamTexture, landTexture, neonRoadTexture, ROAD_PICTURE_M, roadTexture } from "./textures.ts";
import { type PlantName, type Planting, SCENERY, type Scenery, SMALL } from "./themes.ts";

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
/** Pictures on the side of a deck repeat every so many meters. */
const DECK_PICTURE_M = 4;
const PILLAR_M = 25;
const PILLARS = CHUNK_M / PILLAR_M;

const kindsOf = ({ plant }: Planting): readonly PlantName[] => (typeof plant === "string" ? [plant] : plant);

/** The most of each plant in any scenery of a theme, so every chunk has room for them. */
function makeCounts(theme: ThemeName): Map<PlantName, number> {
  const most = new Map<PlantName, number>();
  for (const scenery of SCENERY[theme]) {
    const here = new Map<PlantName, number>();
    for (const planting of scenery.plants) for (const plant of kindsOf(planting)) here.set(plant, (here.get(plant) ?? 0) + Math.ceil(planting.count));
    for (const [plant, count] of here) most.set(plant, Math.max(most.get(plant) ?? 0, count));
  }
  return most;
}

interface Rail {
  shape: THREE.BufferGeometry;
  material: THREE.Material;
  /** One after the other: left, right, left, and so on. */
  colors: readonly number[];
  isAt: (m: number, side: number, phase: number) => boolean;
}

/** What one world needs beside its plants. Made when it is first shown. */
interface Ways {
  road: THREE.Material;
  /** The top and the sides of the deck, if the road has one. */
  deck?: { top: THREE.Material; side: THREE.Material };
  rail?: Rail;
}

/** What all chunks share. */
export interface Shapes {
  land: THREE.Material;
  foam: THREE.MeshBasicMaterial;
  plants: Record<PlantName, THREE.BufferGeometry>;
  standing: THREE.Material;
  /** Grass and grain in the wind. */
  swaying: THREE.Material;
  pillar: THREE.BufferGeometry;
  around: Surroundings;
  ways: (theme: ThemeName) => Ways;
}

export function makeShapes(models: Models): Shapes {
  const around = newSurroundings();
  const made = new Map<ThemeName, Ways>();
  return {
    land: weathered(new THREE.MeshLambertMaterial({ map: landTexture(), vertexColors: true }), around),
    foam: new THREE.MeshBasicMaterial({ map: foamTexture(), transparent: true, depthWrite: false, opacity: 0.9 }),
    plants: { ...Object.fromEntries(models), ...makePlants() } as Record<PlantName, THREE.BufferGeometry>,
    standing: standingMaterial(around),
    swaying: swayingMaterial(around),
    // Its top is at 0, and it is 1 m high until it is stretched to the ground.
    pillar: new THREE.CylinderGeometry(0.75, 0.75, 1, 10, 1, true).translate(0, -0.5, 0),
    around,
    ways: (theme) => {
      if (!made.has(theme)) made.set(theme, makeWays(theme, around));
      return made.get(theme)!;
    },
  };
}

const DECK_TOPS: Partial<Record<ThemeName, number>> = { kart: 0xf4f1ea, platformer: 0x5dbb68, neon: 0x1c1d2e, city: 0xb7b3aa };

function makeWays(theme: ThemeName, around: Surroundings): Ways {
  const plain = (color: number) => weathered(new THREE.MeshLambertMaterial({ color }), around);
  const road = weathered(new THREE.MeshLambertMaterial({ map: roadTexture(theme) }), around, true);
  if (theme === "neon") Object.assign(road, { emissive: new THREE.Color(0xffffff), emissiveMap: neonRoadTexture() });
  const always = () => true;
  const white = [0xffffff];
  const rails: Partial<Record<ThemeName, Rail>> = {
    mountain: { shape: rail(0.72, 0.3, 0.06, 0.1), material: plain(0xd9d8d3), colors: white, isAt: (m, side, phase) => riseAt(m, side, phase) < 0.35 },
    coast: { shape: rail(0.62, 0.34, 0.24, 0.3), material: plain(0xf3e6cf), colors: white, isAt: (_, side) => side > 0 },
    forest: { shape: rail(0.9, 0.16, 0.12, 0.16), material: plain(0x8a6545), colors: white, isAt: (m, side, phase) => riseAt(m, side, phase) < 0.25 },
    kart: { shape: rail(0.42, 0.42, 0.4, 0.4), material: plain(0xffffff), colors: [0xe8443c, 0xe8443c, 0xffffff, 0xffffff], isAt: always },
    neon: { shape: rail(0.8, 0.1, 0.1, 0.08), material: new THREE.MeshBasicMaterial({ color: 0xffffff }), colors: [0xff3fa8, 0x37e6ff], isAt: always },
    city: { shape: rail(0.75, 0.62, 0.22, 0.3), material: plain(0xc9c5bc), colors: white, isAt: always },
  };
  const top = DECK_TOPS[theme];
  return { road, rail: rails[theme], ...(top !== undefined && { deck: { top: plain(top), side: new THREE.MeshLambertMaterial({ map: deckTexture(theme) }) } }) };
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
  /** For what floats, it says how high above the road. */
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
const [GRAVEL, SAND, WET, SNOW, EARTH] = [0x8f887c, 0xecd3a0, 0xb99a6c, 0xf2f5f8, 0x7d6748].map((hex) => new THREE.Color(hex)) as [THREE.Color, THREE.Color, THREE.Color, THREE.Color, THREE.Color];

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
  private readonly roadMesh: THREE.Mesh;
  /** The two edges of a deck beside the road, and what is below them. */
  private readonly deckTop: THREE.Mesh<THREE.BufferGeometry, THREE.Material>;
  private readonly deckSide: THREE.Mesh<THREE.BufferGeometry, THREE.Material>;
  private readonly pillars: THREE.InstancedMesh;
  private readonly land: THREE.BufferGeometry;
  private readonly foam: THREE.Mesh<THREE.BufferGeometry, THREE.Material>;
  private readonly rails: THREE.InstancedMesh;
  /** Only those of the theme. */
  private readonly plants = new Map<PlantName, THREE.InstancedMesh>();
  private readonly standing = new Map<PlantName, Standing[]>();
  private readonly shapes: Shapes;
  private railing: { m: number; side: number }[] = [];
  private hasGrass = true;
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

    this.rails = new THREE.InstancedMesh(new THREE.BufferGeometry(), shapes.land, RAILS * 2);
    this.roadMesh = new THREE.Mesh(this.road, shapes.land);
    // Seen from behind, clockwise: up the left side, over the top, down the right side, and back below.
    this.deckTop = new THREE.Mesh(strip(4, [1]), shapes.land);
    pictures(this.deckTop.geometry, [0, 1, 0, 1], DECK_PICTURE_M);
    this.deckSide = new THREE.Mesh(strip(6, [1, 3]), shapes.land);
    this.deckSide.geometry.setAttribute("uv", new THREE.BufferAttribute(new Float32Array(ROWS * 6 * 2), 2));
    this.pillars = new THREE.InstancedMesh(shapes.pillar, shapes.land, PILLARS * 2);
    const surfaces = [this.roadMesh, new THREE.Mesh(this.land, shapes.land), this.deckTop, this.deckSide];
    for (const mesh of surfaces) mesh.receiveShadow = true;
    this.add(...surfaces, this.foam, this.rails, this.pillars);
  }

  private add(...all: THREE.Mesh[]) {
    // The whole chunk is hidden by distance, so its parts need no check of their own.
    for (const mesh of all) mesh.frustumCulled = false;
    this.group.add(...all);
  }

  /** Before a ride, as the world can't change during it. */
  private setTheme(theme: ThemeName) {
    this.theme = theme;
    for (const mesh of this.plants.values()) {
      this.group.remove(mesh);
      mesh.dispose();
    }
    this.plants.clear();
    this.standing.clear();
    for (const [name, count] of makeCounts(theme)) {
      const isSmall = SMALL.has(name);
      const mesh = new THREE.InstancedMesh(this.shapes.plants[name], isSmall ? this.shapes.swaying : this.shapes.standing, count);
      mesh.castShadow = this.casts && !isSmall && name !== "cloud";
      this.plants.set(name, mesh);
      this.standing.set(name, []);
    }
    this.add(...this.plants.values());
    const { road, deck, rail } = this.shapes.ways(theme);
    this.roadMesh.material = road;
    this.foam.visible = theme === "coast";
    this.rails.visible = rail !== undefined;
    if (rail) {
      this.rails.geometry = rail.shape;
      this.rails.material = rail.material;
      for (let i = 0; i < RAILS * 2; i++) this.rails.setColorAt(i, color.setHex(rail.colors[i % rail.colors.length]!));
      this.rails.instanceColor!.needsUpdate = true;
    }
    this.rails.castShadow = this.casts;
    this.deckTop.visible = this.deckSide.visible = deck !== undefined;
    this.pillars.visible = DECKS[theme]?.hasPillars === true;
    if (deck) {
      this.deckTop.material = deck.top;
      this.deckSide.material = this.pillars.material = deck.side;
    }
  }

  /** Grass is the first thing to go (VIEW-14). */
  showGrass(on: boolean) {
    this.hasGrass = on;
    for (const [name, mesh] of this.plants) mesh.visible = mesh.count > 0 && (on || !SMALL.has(name));
  }

  castShadows(on: boolean) {
    if (this.casts === on) return;
    this.casts = on;
    this.rails.castShadow = on;
    for (const [name, mesh] of this.plants) mesh.castShadow = on && !SMALL.has(name) && name !== "cloud";
  }

  /** `before` is the scenery of the chunk before it, so the color of the land changes gradually. */
  fill(index: number, road: Road, theme: ThemeName, seed: number, scenery: number, before: number) {
    this.index = index;
    this.scenery = scenery;
    if (theme !== this.theme || this.plants.size === 0) this.setTheme(theme);
    this.phase = phaseOf(seed);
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
    if (DECKS[this.theme]) this.fillDeck(fromM, road);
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

  private fillDeck(fromM: number, road: Road) {
    const { half, thick, hasPillars } = DECKS[this.theme]!;
    const [tops, sides, uvs] = [attribute(this.deckTop.geometry, "position"), attribute(this.deckSide.geometry, "position"), attribute(this.deckSide.geometry, "uv")];
    const normals = attribute(this.deckSide.geometry, "normal");
    for (let row = 0; row < ROWS; row++) {
      const m = fromM + row * CELL_M;
      road.place(m, place);
      const [dx, dz] = [place.x - this.origin.x, place.z - this.origin.z];
      const [rightX, rightZ] = [Math.cos(place.heading), Math.sin(place.heading)];
      const top = place.y - this.origin.y - DECK_BELOW_M;
      const deep = thick ?? place.y - place.level + 2;
      const along = (row * CELL_M) / DECK_PICTURE_M;
      [-half, -HALF_ROAD_M, HALF_ROAD_M, half].forEach((side, i) => tops.setXYZ(row * 4 + i, dx + rightX * side, top, dz + rightZ * side));
      for (let i = 0; i < 6; i++) {
        const [side, up, face] = DECK_CORNERS[i]!;
        const at = row * 6 + i;
        sides.setXYZ(at, dx + rightX * side * half, top - (up ? 0 : deep), dz + rightZ * side * half);
        normals.setXYZ(at, rightX * face, face === 0 ? -1 : 0, rightZ * face);
        // From the top down, so the pattern hangs on the edge of the road.
        uvs.setXY(at, along, face === 0 ? side : up ? 0 : -deep / DECK_PICTURE_M);
      }
    }
    for (const one of [tops, sides, uvs, normals]) one.needsUpdate = true;
    if (!hasPillars) return;
    for (let i = 0; i < PILLARS * 2; i++) {
      road.place(fromM + (Math.floor(i / 2) + 0.5) * PILLAR_M, place);
      this.put(this.pillars, i, place, i % 2 === 0 ? -3.4 : 3.4, -thick!, 1, 0, 0, place.y - place.level + 9);
    }
    this.pillars.instanceMatrix.needsUpdate = true;
  }

  /** Into `color`: gravel beside the road, rock where it is steep, sand by the sea, else grass. */
  private paint(m: number, side: number, above: number, steep: number, scenery: Scenery, before: Scenery, newer: number) {
    const far = Math.abs(side);
    const patch = 0.5 + 0.28 * Math.sin(m * 0.071 + side * 0.19) + 0.22 * Math.sin(m * 0.031 - side * 0.11);
    color.setHex(before.grass).lerp(other.setHex(scenery.grass), newer);
    const bare = before.bare + (scenery.bare - before.bare) * newer;
    const rock = Math.max(ease((steep - 0.42) / 0.35), ease((patch - 1.05 + bare) / 0.25) * Math.min(1, bare * 2.4));
    color.lerp(other.setHex(before.rock).lerp(shade.setHex(scenery.rock), newer), rock);
    if (DECKS[this.theme]) {
      // The sand where the meadow ends in the water.
      // Clouds are brighter than any ground.
      if (this.theme === "kart") color.multiplyScalar(1.45);
      if (this.theme === "platformer") color.lerp(SAND, 1 - ease((above - 0.45) / 0.5));
      color.multiplyScalar(0.94 + 0.12 * patch);
      return;
    }
    if (this.theme === "mountain") {
      // Old snow on the high side of the barest stretches.
      if (bare > 0.3) color.lerp(SNOW, ease((far - 55) / 40) * ease((patch - 0.35) / 0.3) * riseAt(m, side, this.phase) * 0.9);
    } else if (this.theme === "coast" && side > 0) {
      color.lerp(SAND, ease((3.4 - above) / 1.6) * (1 - ease((above - 1.6) / 1.5) * rock));
      color.lerp(WET, ease((0.55 - above) / 0.5));
    }
    color.lerp(this.theme === "forest" ? EARTH : GRAVEL, 1 - ease((far - 5) / 2.6));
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
    for (const planting of scenery.plants) {
      const { count, from, to, size, colors, where, inRow, floats, onDeck } = planting;
      const kinds = kindsOf(planting);
      // Less than one in 100 m: in some of them.
      const many = Number.isInteger(count) ? count : Math.floor(count + random());
      for (let i = 0; i < many; i++) {
        const plant = kinds.length === 1 ? kinds[0]! : kinds[Math.floor(random() * kinds.length)]!;
        const all = this.standing.get(plant)!;
        const spread = random();
        const m = (this.index + (inRow ? (Math.floor(i / 2) + 0.5) / Math.ceil(many / 2) : spread)) * CHUNK_M;
        const far = from + (to - from) * random() ** 1.5;
        const isLeft = inRow ? i % 2 === 0 : random() < 0.5;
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
        const facing = inRow ? (isLeft ? -Math.PI / 2 : Math.PI / 2) : isHouse ? Math.round(turned) * 0.2 : turned;
        const above = floats ? floats[0] + (floats[1] - floats[0]) * random() : -DECK_BELOW_M;
        this.plants.get(plant)!.setColorAt(all.length, color.setHex(tint).multiplyScalar(isHouse || inRow ? 1 : light));
        all.push({
          m, side, size: big, turn: facing,
          sink: isHouse ? -0.4 : floats || onDeck ? 0 : plant === "rock" ? 0.1 : 0.08,
          ground: floats || onDeck ? { y: 1, level: 0, own: above } : groundAt(this.theme, m, side, this.phase),
        });
      }
    }
    for (const [name, mesh] of this.plants) {
      mesh.count = this.standing.get(name)!.length;
      mesh.visible = mesh.count > 0 && (this.hasGrass || !SMALL.has(name));
      if (mesh.instanceColor) mesh.instanceColor.needsUpdate = true;
    }
  }

  /** Mostly only where the land goes down beside the road. */
  private chooseRails() {
    this.railing = [];
    const { rail } = this.shapes.ways(this.theme);
    if (!rail) return;
    for (let i = 0; i < RAILS; i++) {
      const m = this.index * CHUNK_M + i * RAIL_M;
      for (const side of [-1, 1]) if (rail.isAt(m, side, this.phase)) this.railing.push({ m, side });
    }
  }

  private put(mesh: THREE.InstancedMesh, i: number, at: Place, side: number, up: number, size: number, turned: number, tilt: number, tall = size) {
    angles.set(tilt, turned - at.heading, 0);
    spot.set(at.x - this.origin.x + Math.cos(at.heading) * side, at.y - this.origin.y + up, at.z - this.origin.z + Math.sin(at.heading) * side);
    mesh.setMatrixAt(i, matrix.compose(spot, turn.setFromEuler(angles), scale.set(size, tall, size)));
  }
}

/** Of a deck: left or right, top or bottom, and where the face looks (0 is down). In the order of its columns. */
const DECK_CORNERS = [[-1, false, -1], [-1, true, -1], [1, true, 1], [1, false, 1], [1, false, 0], [-1, false, 0]] as const;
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
