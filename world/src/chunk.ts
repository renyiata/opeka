import * as THREE from "three";
import { DECK_BELOW_M, DECKS, type Ground, groundAt, HALF_ROAD_M, phaseOf, riseAt, shoreAt } from "./land.ts";
import type { ThemeName } from "./messages.ts";
import type { Models } from "./models.ts";
import { makePlants } from "./plants.ts";
import { mulberry } from "./random.ts";
import { CELL_M, ease, newPlace, type Place, type Road } from "./road.ts";
import { FADE_FROM, inAir } from "./air.ts";
import { POOL, ROUND, Soft, softMaterial, SQUARE } from "./soft.ts";
import { floating, newSurroundings, shadowMaterial, standingMaterial, type Surroundings, swayingMaterial, weathered } from "./surface.ts";
import { deckTexture, foamTexture, LAND_PICTURE_M, landTexture, neonRoadTexture, ROAD_PICTURE_M, roadTexture } from "./textures.ts";
import { type PlantName, type Planting, SCENERY, type Scenery, SMALL } from "./themes.ts";

export const CHUNK_M = 100;
const ROWS = CHUNK_M / CELL_M + 1;
/**
 * The positions of the vertices across the road, closer together near it. The bends are wide enough that the outer ones
 * never cross.
 */
const ACROSS = [
  -125, -108, -92, -78, -66, -55, -45, -36, -28, -21, -15, -10.5, -7.5, -5.4, -HALF_ROAD_M,
  HALF_ROAD_M, 5.4, 7.5, 10.5, 15, 21, 28, 36, 45, 55, 66, 78, 92, 108, 125,
];
/** The last column whose height is that of the land. */
const LAST_M = 107;
const RAIL_M = 5;
const RAILS = CHUNK_M / RAIL_M;
/** The edge of the water: where the foam begins and ends, measured from the shore line. */
const FOAM = [-9, 5];
/** The texture on the side of a deck repeats after this many meters. */
const DECK_PICTURE_M = 4;
/** Larger where the wall has a pattern that would flicker in the distance. 100 m must be a multiple of it. */
const WALL_PICTURE_M = 10;
/** How far the walls of a deck reach below the sea, because the sea ahead can be that much lower. */
const WALL_BELOW_M = 90;

const kindsOf = ({ plant }: Planting): readonly PlantName[] => (typeof plant === "string" ? [plant] : plant);

/** The highest count of each plant in any scenery of a theme, so every chunk has room for them. */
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
  /** Used in turn: left, right, left, and so on. */
  colors: readonly number[];
  isAt: (m: number, side: number, phase: number) => boolean;
}

/** What one world needs beside its plants. Created when it is first shown. */
interface Ways {
  road: THREE.Material;
  /** The materials for the top and the sides of the deck, if the road has one. */
  deck?: { top: THREE.Material; side: THREE.Material };
  rail?: Rail;
}

/** Geometries and materials that all chunks share. */
export interface Shapes {
  land: THREE.Material;
  foam: THREE.MeshBasicMaterial;
  plants: Record<PlantName, THREE.BufferGeometry>;
  standing: THREE.Material;
  /** The material for grass and grain in the wind. */
  swaying: THREE.Material;
  /** The material for contact shadows and lamp light. */
  soft: THREE.ShaderMaterial;
  around: Surroundings;
  /** The shadow material for objects on the land. */
  shadow: THREE.Material;
  /** The same material with fading at the end of the view. It costs more, so it is only used far away. */
  fading: Map<THREE.Material, THREE.Material>;
  ways: (theme: ThemeName) => Ways;
}

export function makeShapes(models: Models): Shapes {
  const around = newSurroundings();
  const made = new Map<ThemeName, Ways>();
  const fading = new Map<THREE.Material, THREE.Material>();
  const twice = <M extends THREE.Material>(make: () => M) => twiceIn(fading, make);
  const land = landTexture();
  around.soil.value = land;
  return {
    fading,
    shadow: shadowMaterial(around),
    land: twice(() => weathered(new THREE.MeshLambertMaterial({ map: land, vertexColors: true }), around)),
    foam: floating(new THREE.MeshBasicMaterial({ map: foamTexture(), transparent: true, depthWrite: false, opacity: 0.9 }), around),
    soft: softMaterial(around.air, around, around.tide),
    plants: { ...Object.fromEntries(models), ...makePlants() } as Record<PlantName, THREE.BufferGeometry>,
    standing: twice(() => standingMaterial(around)),
    swaying: twice(() => swayingMaterial(around)),
    around,
    ways: (theme) => {
      if (!made.has(theme)) made.set(theme, makeWays(theme, around, twice));
      return made.get(theme)!;
    },
  };
}

function twiceIn<M extends THREE.Material>(fading: Map<THREE.Material, THREE.Material>, make: () => M): M {
  const [near, far] = [make(), make()];
  far.alphaToCoverage = true;
  // Alpha only controls the coverage. The picture itself must stay opaque, or the page behind it would shine through.
  Object.assign(far, { blending: THREE.CustomBlending, blendSrc: THREE.OneFactor, blendDst: THREE.ZeroFactor, blendSrcAlpha: THREE.OneFactor, blendDstAlpha: THREE.OneFactor });
  fading.set(near, far);
  return near;
}

const DECK_TOPS: Partial<Record<ThemeName, number>> = { kart: 0xf4f1ea, platformer: 0x5dbb68, neon: 0x1c1d2e, city: 0xb7b3aa };

function makeWays(theme: ThemeName, around: Surroundings, twice: <M extends THREE.Material>(make: () => M) => M): Ways {
  const plain = (color: number) => twice(() => weathered(new THREE.MeshLambertMaterial({ color }), around));
  const [map, shines] = [roadTexture(theme), theme === "neon" ? neonRoadTexture() : null];
  const road = twice(() => weathered(new THREE.MeshLambertMaterial({ map, ...(shines && { emissive: new THREE.Color(0xffffff), emissiveMap: shines }) }), around, true));
  const always = () => true;
  const white = [0xffffff];
  const rails: Partial<Record<ThemeName, Rail>> = {
    mountain: { shape: rail(0.72, 0.3, 0.06, 0.1), material: plain(0xd9d8d3), colors: white, isAt: (m, side, phase) => riseAt(m, side, phase) < 0.35 },
    coast: { shape: rail(0.62, 0.34, 0.24, 0.3), material: plain(0xf3e6cf), colors: white, isAt: (_, side) => side > 0 },
    forest: { shape: rail(0.9, 0.16, 0.12, 0.16), material: plain(0x8a6545), colors: white, isAt: (m, side, phase) => riseAt(m, side, phase) < 0.25 },
    kart: { shape: rail(0.42, 0.42, 0.4, 0.4), material: plain(0xffffff), colors: [0xe8443c, 0xe8443c, 0xffffff, 0xffffff], isAt: always },
    neon: { shape: rail(0.8, 0.1, 0.1, 0.08), material: twice(() => inAir(new THREE.MeshBasicMaterial({ color: 0xffffff }), around.air)), colors: [0xff3fa8, 0x37e6ff], isAt: always },
    city: { shape: rail(0.75, 0.62, 0.22, 0.3), material: plain(0xc9c5bc), colors: white, isAt: always },
  };
  const top = DECK_TOPS[theme];
  if (top === undefined) return { road, rail: rails[theme] };
  const wall = deckTexture(theme);
  return { road, rail: rails[theme], deck: { top: plain(top), side: twice(() => inAir(new THREE.MeshLambertMaterial({ map: wall }), around.air)) } };
}

/** One piece of a guard rail or a low wall: a beam and its post. */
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

/** Plants that get a rectangular contact shadow. All other large ones get a round one. */
const HAS_CORNERS = /^(shop|tower|block|home|house|chalet|bigBarn|smallBarn|openBarn|silo|windmill|waterTower|neonTower|grassBlock|tallBlock|crate|hedge|logStack|tent)/;
/** Plants that are too thin for a contact shadow, or in the air. */
const HAS_NO_SPOT = new Set<PlantName>(["lamp", "neonLamp", "neonSign", "pylon", "cloud", "island", "woodFence", "flag", "mushroom", "flowers", "loop"]);
/**
 * The position of the light in the shape of a lamp or sign, the size of its halo, and how much of the road it lights.
 */
const SHINES: Partial<Record<PlantName, { y: number; z: number; size: number; pool: number; strength: number }>> = {
  lamp: { y: 6.45, z: -1.45, size: 1.7, pool: 5, strength: 0.75 },
  neonLamp: { y: 6.45, z: -0.85, size: 1.5, pool: 4.4, strength: 0.6 },
  neonSign: { y: 5.7, z: 0.3, size: 4.2, pool: 0, strength: 0.34 },
  pylon: { y: 2, z: 0, size: 1.9, pool: 0, strength: 0.5 },
};
/** The number of segments of a light pool on the road, so that it follows a slope. */
const POOL_PARTS = 3;
/** Long objects on the deck that lie on the road at any slope. All others stand upright. */
const LIES = new Set<PlantName>(["hedge", "crate", "spring"]);
/** The strip at the edge of the road that hides the gap to the land below. */
const HEM_M = 0.5;
const ROAD_COLUMNS = [[-HALF_ROAD_M, HEM_M], [-HALF_ROAD_M, 0], [HALF_ROAD_M, 0], [HALF_ROAD_M, HEM_M]] as const;
const WARM = new THREE.Color(1, 0.7, 0.38);

/** The place of a plant. It is kept, so that blending to another road only changes the height (VIEW-9). */
interface Standing {
  m: number;
  side: number;
  size: number;
  turn: number;
  sink: number;
  /** For a floating object, the height above the road. */
  ground: Ground;
  /** If false, it is on the deck of the road or in the air. */
  isOnLand: boolean;
  isInAir: boolean;
}
/** A light that shines on the road. It is drawn without real lights (VIEW-14). */
export interface Lamp {
  m: number;
  side: number;
  up: number;
  color: THREE.Color;
}

const matrix = new THREE.Matrix4();
const turn = new THREE.Quaternion();
const turnedBy = new THREE.Quaternion();
const UP = new THREE.Vector3(0, 1, 0);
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
  /** The origin of the group along the road, in meters. */
  readonly origin = newPlace();
  private theme: ThemeName = "mountain";
  private phase = 0;
  private casts = true;
  private fades = false;
  /** One instanced mesh for each plant. The numbers for its lift belong to the chunk. */
  private readonly own = new Map<PlantName, THREE.BufferGeometry>();
  /** The lamps, from near to far. */
  readonly lamps: Lamp[] = [];
  private readonly road: THREE.BufferGeometry;
  private readonly roadMesh: THREE.Mesh;
  /** The top and the sides of a deck beside the road. */
  private readonly deckTop: THREE.Mesh<THREE.BufferGeometry, THREE.Material>;
  private readonly deckSide: THREE.Mesh<THREE.BufferGeometry, THREE.Material>;
  private readonly land: THREE.BufferGeometry;
  private readonly foam: THREE.Mesh<THREE.BufferGeometry, THREE.Material>;
  private readonly rails: THREE.InstancedMesh;
  /** Only the plants of the theme. */
  private readonly plants = new Map<PlantName, THREE.InstancedMesh>();
  private readonly standing = new Map<PlantName, Standing[]>();
  private soft: Soft | null = null;
  private readonly shapes: Shapes;
  private railing: { m: number; side: number }[] = [];
  private hasGrass = true;
  /** Has one more row before and after it, for correct normals at both ends. */
  private readonly heights = new Float32Array((ROWS + 2) * ACROSS.length);
  /** For each vertex: how much it follows the sea, and that value times the height of the sea when it was built. */
  private readonly follows = new Float32Array((ROWS + 2) * ACROSS.length);
  private readonly seas = new Float32Array((ROWS + 2) * ACROSS.length);
  private grounds: Ground[] = [];

  constructor(shapes: Shapes) {
    this.shapes = shapes;
    this.road = strip(ROAD_COLUMNS.length, []);
    this.land = strip(ACROSS.length, [ACROSS.indexOf(-HALF_ROAD_M)]);
    this.land.setAttribute("color", new THREE.BufferAttribute(new Float32Array(ROWS * ACROSS.length * 4), 4));
    this.land.setAttribute("lift", new THREE.BufferAttribute(new Float32Array(ROWS * ACROSS.length * 2), 2));
    pictures(this.road, [0, 0, 1, 1], ROAD_PICTURE_M);
    // The direction and slope of the road, for the reflections on a wet road.
    this.road.setAttribute("ahead", new THREE.BufferAttribute(new Float32Array(ROWS * ROAD_COLUMNS.length * 3), 3));
    pictures(this.land, ACROSS.map((side) => side / LAND_PICTURE_M), LAND_PICTURE_M);
    this.foam = new THREE.Mesh(strip(FOAM.length, []), shapes.foam);
    pictures(this.foam.geometry, [0, 1], LAND_PICTURE_M);
    this.foam.geometry.setAttribute("lift", new THREE.BufferAttribute(new Float32Array(ROWS * FOAM.length * 2), 2));
    this.foam.renderOrder = 1;

    this.rails = new THREE.InstancedMesh(new THREE.BufferGeometry(), shapes.land, RAILS * 2);
    this.roadMesh = new THREE.Mesh(this.road, shapes.land);
    // The outline of the deck, clockwise from behind: up the left side, over the top, down the right side, and back
    // below.
    this.deckTop = new THREE.Mesh(strip(4, [1]), shapes.land);
    pictures(this.deckTop.geometry, [0, 1, 0, 1], DECK_PICTURE_M);
    this.deckSide = new THREE.Mesh(strip(6, [1, 3]), shapes.land);
    this.deckSide.geometry.setAttribute("uv", new THREE.BufferAttribute(new Float32Array(ROWS * 6 * 2), 2));
    const surfaces = [this.roadMesh, new THREE.Mesh(this.land, shapes.land), this.deckTop, this.deckSide];
    for (const mesh of surfaces) mesh.receiveShadow = true;
    this.add(...surfaces, this.foam, this.rails);
  }

  private add(...all: THREE.Mesh[]) {
    // The whole chunk is hidden by distance, so its parts need no frustum culling of their own.
    for (const mesh of all) mesh.frustumCulled = false;
    this.group.add(...all);
  }

  /** Called before a ride, because the world can't change during it. */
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
      const mesh = new THREE.InstancedMesh(this.shapeOf(name, count), isSmall ? this.shapes.swaying : this.shapes.standing, count);
      mesh.customDepthMaterial = this.shapes.shadow;
      mesh.castShadow = this.casts && !isSmall && name !== "cloud";
      this.plants.set(name, mesh);
      this.standing.set(name, []);
    }
    if (this.soft) this.group.remove(this.soft.mesh);
    this.soft?.mesh.geometry.dispose();
    let spots = 0;
    for (const [name, count] of makeCounts(theme)) spots += count * ((HAS_NO_SPOT.has(name) || SMALL.has(name) ? 0 : 1) + (SHINES[name] ? 1 + (SHINES[name].pool > 0 ? POOL_PARTS : 0) : 0));
    this.soft = new Soft(this.shapes.soft, spots);
    this.add(this.soft.mesh, ...this.plants.values());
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
    if (deck) {
      this.deckTop.material = deck.top;
      this.deckSide.material = deck.side;
    }
    this.fades = false;
  }

  /** All chunks share the vertex data of the plant, but not its lift. */
  private shapeOf(name: PlantName, count: number) {
    const known = this.own.get(name);
    if (known && known.getAttribute("lift").count >= count) return known;
    const shared = this.shapes.plants[name];
    const shape = new THREE.BufferGeometry().setIndex(shared.getIndex());
    for (const [key, one] of Object.entries(shared.attributes)) shape.setAttribute(key, one);
    shape.setAttribute("lift", new THREE.InstancedBufferAttribute(new Float32Array(count * 2), 2));
    this.own.set(name, shape);
    return shape;
  }

  /**
   * `aheadM` is where the chunk begins, and `farM` the distance beyond which nothing is visible. Near chunks are drawn
   * without fading, which costs less.
   */
  fade(aheadM: number, farM: number) {
    const on = Math.hypot(aheadM + CHUNK_M, ACROSS.at(-1)! + 10) > farM * FADE_FROM;
    if (on === this.fades) return;
    this.fades = on;
    for (const one of this.group.children as THREE.Mesh<THREE.BufferGeometry, THREE.Material>[]) {
      for (const [near, far] of this.shapes.fading) if (one.material === near || one.material === far) one.material = on ? far : near;
    }
  }

  /** Grass is the first thing to be left out (VIEW-14). */
  showGrass(on: boolean) {
    this.hasGrass = on;
    for (const [name, mesh] of this.plants) mesh.visible = mesh.count > 0 && (on || !SMALL.has(name));
  }

  /** Shows the contact shadows and, at night, the light of lamps. */
  showSoft(hasShade: boolean, hasLight: boolean) {
    this.soft?.show(hasShade, hasLight);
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
    this.chooseLamps();
    this.chooseRails();
    this.grounds = [];
    for (let row = -1; row <= ROWS; row++) for (const side of ACROSS) this.grounds.push(groundAt(theme, index * CHUNK_M + row * CELL_M, side, this.phase));
    this.move(road, SCENERY[theme][scenery]!, SCENERY[theme][before]!, true);
  }

  /**
   * Updates the same land and plants for a road whose height has changed. Called for every frame of the blend, and with
   * `isDone` for the last one.
   */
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
      const lifts = attribute(mesh.geometry, "lift");
      all.forEach((one, i) => {
        const { m, side, size, turn, sink } = one;
        road.place(m, place);
        const lies = !one.isOnLand && LIES.has(name);
        this.put(mesh, i, place, side, this.standsAt(one) - place.y - (sink + this.steepAt(one, name)) * size, size, turn, lies ? Math.atan(place.slope) : 0);
        if (one.isOnLand) lifts.setXY(i, ...this.liftAt(m, side));
        else lifts.setXY(i, 0, 0);
      });
      mesh.instanceMatrix.needsUpdate = lifts.needsUpdate = true;
    }
    this.fillSoft(road);
  }

  /** Plants on the land stand on the drawn surface, or they would float where it is curved. */
  private standsAt({ m, side, ground, isOnLand }: Standing) {
    return isOnLand ? this.landAt(m, side) : heightOf(ground, place);
  }

  /** Plants on a slope are a little lower, so that no edge is in the air. */
  private steepAt({ m, side, size, isOnLand }: Standing, name: PlantName) {
    if (!isOnLand) return 0;
    if (DECKS[this.theme]) {
      // Houses are large and their streets climb with the road, so the lowest edge has to reach the ground.
      const shape = this.shapes.plants[name];
      if (!shape.boundingBox) shape.computeBoundingBox();
      const { min, max } = shape.boundingBox!;
      const half = (Math.max(max.x - min.x, max.z - min.z) / 2) * size;
      const here = this.landAt(m, side);
      const ends = [[half, 0], [-half, 0], [0, half], [0, -half]] as const;
      const [ahead, back, right, left] = ends.map(([along, across]) => Math.max(0, here - this.landAt(m + along, side + across))) as [number, number, number, number];
      return (Math.max(ahead, back) + Math.max(right, left)) / size;
    }
    const [across, ahead] = [this.landAt(m, side + 1) - this.landAt(m, side - 1), this.landAt(m + 2, side) - this.landAt(m - 2, side)];
    return Math.min(0.5, 0.25 * Math.hypot(across, ahead / 2));
  }

  /** The height of the land as drawn, which differs a little from the exact one. */
  private landAt(m: number, side: number) {
    return this.between(this.heights, m, side);
  }

  private liftAt(m: number, side: number): [number, number] {
    return [this.between(this.follows, m, side), this.between(this.seas, m, side)];
  }

  private between(field: Float32Array, m: number, side: number) {
    const row = Math.min(ROWS, Math.max(0, (m - this.index * CHUNK_M) / CELL_M + 1));
    let i = 1;
    while (i < ACROSS.length - 1 && ACROSS[i]! < side) i++;
    const across = Math.min(1, Math.max(0, (side - ACROSS[i - 1]!) / (ACROSS[i]! - ACROSS[i - 1]!)));
    const before = Math.floor(row);
    const at = (r: number) => {
      const first = Math.min(ROWS + 1, r) * ACROSS.length + i - 1;
      return field[first]! + (field[first + 1]! - field[first]!) * across;
    };
    return at(before) + (at(before + 1) - at(before)) * (row - before);
  }

  private fillSoft(road: Road) {
    const soft = this.soft!;
    const { origin } = this;
    const deck = DECKS[this.theme];
    soft.begin();
    /** Adds a point to the right and ahead of `place`, in the coordinates of the chunk. */
    const put = (into: number[], right: number, ahead: number, y: number) => {
      const [cos, sin] = [Math.cos(place.heading), Math.sin(place.heading)];
      into.push(place.x - origin.x + cos * right + sin * ahead, y - origin.y, place.z - origin.z + sin * right - cos * ahead);
    };
    for (const [name, all] of this.standing) {
      if (SMALL.has(name) || HAS_NO_SPOT.has(name)) continue;
      const shape = this.shapes.plants[name];
      if (!shape.boundingBox) shape.computeBoundingBox();
      const { min, max } = shape.boundingBox!;
      const isSquare = HAS_CORNERS.test(name);
      for (const { m, side, size, turn, isOnLand, isInAir } of all) {
        if (isInAir) continue;
        const isOnDeck = !isOnLand;
        const wide = (value: number) => (isSquare ? value * size + Math.min(2.4, value * size * 0.5) : value * size * 0.92);
        const round = (max.x - min.x + max.z - min.z) / 4;
        const [halfX, halfZ] = isSquare ? [wide((max.x - min.x) / 2), wide((max.z - min.z) / 2)] : [wide(round), wide(round)];
        const [middleX, middleZ] = [((max.x + min.x) / 2) * size, ((max.z + min.z) / 2) * size];
        road.place(m, place);
        const corners: number[] = [];
        const lifts: number[] = [];
        for (const [u, v] of [[-1, -1], [1, -1], [-1, 1], [1, 1]] as const) {
          const [x, z] = [middleX + u * halfX, middleZ + v * halfZ];
          const right = x * Math.cos(turn) + z * Math.sin(turn);
          const ahead = x * Math.sin(turn) - z * Math.cos(turn);
          put(corners, side + right, ahead, isOnDeck ? place.y - DECK_BELOW_M + place.slope * ahead + 0.04 : this.landAt(m + ahead, side + right) + 0.06);
          lifts.push(...(isOnDeck ? [0, 0] : this.liftAt(m + ahead, side + right)));
        }
        soft.flat(isSquare ? SQUARE! : ROUND!, corners, [-1, 1, -1, 1], 1, 0, 0, lifts);
      }
    }
    for (const isPool of [true, false]) {
      for (const [name, all] of this.standing) {
        const shine = SHINES[name];
        if (!shine || (isPool && shine.pool === 0)) continue;
        const colors = this.plants.get(name)!;
        all.forEach((one, i) => {
          const { m, side, size, turn } = one;
          if (name === "lamp") color.copy(WARM);
          else colors.getColorAt(i, color);
          color.multiplyScalar(shine.strength * (isPool ? 0.55 : 1));
          road.place(m, place);
          const z = shine.z * size;
          const [right, ahead] = [side + z * Math.sin(turn), -z * Math.cos(turn)];
          if (!isPool) {
            const spot: number[] = [];
            put(spot, right, ahead, this.standsAt(one) + shine.y * size);
            soft.halo(spot[0]!, spot[1]!, spot[2]!, shine.size * size, color.r, color.g, color.b, one.isOnLand ? this.liftAt(m, side) : undefined);
            return;
          }
          // Light falls on the road and its deck, but not in the air beside them.
          const edge = deck?.half ?? right + shine.pool;
          const [from, to] = [Math.max(-edge, right - shine.pool), Math.min(edge, right + shine.pool)];
          const u = [(from - right) / shine.pool, (to - right) / shine.pool] as const;
          for (let part = 0; part < POOL_PARTS; part++) {
            const v = [-1 + (2 * part) / POOL_PARTS, -1 + (2 * (part + 1)) / POOL_PARTS] as const;
            const corners: number[] = [];
            for (const end of v) {
              road.place(m + ahead + end * shine.pool, place);
              put(corners, from, 0, place.y + 0.05);
              put(corners, to, 0, place.y + 0.05);
            }
            soft.flat(POOL!, corners, [u[0], u[1], v[0], v[1]], color.r, color.g, color.b);
          }
        });
      }
    }
    soft.end();
  }

  private fillStrips(fromM: number, road: Road, scenery: Scenery, before: Scenery, isPainted: boolean) {
    const [roads, roadNormals] = [attribute(this.road, "position"), attribute(this.road, "normal")];
    const aheads = attribute(this.road, "ahead");
    const lifts = attribute(this.land, "lift");
    const [lands, normals, colors] = [attribute(this.land, "position"), attribute(this.land, "normal"), attribute(this.land, "color")];
    const columns = ACROSS.length;
    for (let row = -1; row <= ROWS; row++) {
      const m = fromM + row * CELL_M;
      road.place(m, place);
      for (let i = 0, at = (row + 1) * columns; i < columns; i++, at++) {
        const ground = this.grounds[at]!;
        this.heights[at] = heightOf(ground, place);
        this.follows[at] = ground.level;
        this.seas[at] = ground.level * place.level;
      }
    }
    for (let row = 0; row < ROWS; row++) {
      const m = fromM + row * CELL_M;
      road.place(m, place);
      const [dx, dz] = [place.x - this.origin.x, place.z - this.origin.z];
      const [rightX, rightZ] = [Math.cos(place.heading), Math.sin(place.heading)];
      const [aheadX, aheadZ] = [rightZ, -rightX];
      ROAD_COLUMNS.forEach(([side, below], i) => {
        const at = row * ROAD_COLUMNS.length + i;
        roads.setXYZ(at, dx + rightX * side, place.y - below - this.origin.y, dz + rightZ * side);
        roadNormals.setXYZ(at, -aheadX * place.slope, 1, -aheadZ * place.slope);
        aheads.setXYZ(at, aheadX, aheadZ, place.slope);
      });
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
        // The edge goes down with the sea, or it would be visible from the side.
        if (isEdge) lifts.setXY(at, 1, place.level);
        else lifts.setXY(at, this.follows[cell]!, this.seas[cell]!);
        const [nx, nz] = [-rightX * slopeAcross - aheadX * slopeAhead, -rightZ * slopeAcross - aheadZ * slopeAhead];
        const long = Math.hypot(nx, 1, nz);
        normals.setXYZ(at, nx / long, 1 / long, nz / long);
        if (!isPainted) continue;
        this.paint(m, side, y - place.level, Math.abs(slopeAcross), scenery, before, newer);
        colors.setXYZW(at, color.r, color.g, color.b, grassy);
      }
    }
    for (const one of [roads, roadNormals, aheads, lands, normals, lifts]) one.needsUpdate = true;
    if (isPainted) colors.needsUpdate = true;
  }

  private fillDeck(fromM: number, road: Road) {
    const { half, thick } = DECKS[this.theme]!;
    const [tops, sides, uvs] = [attribute(this.deckTop.geometry, "position"), attribute(this.deckSide.geometry, "position"), attribute(this.deckSide.geometry, "uv")];
    const normals = attribute(this.deckSide.geometry, "normal");
    for (let row = 0; row < ROWS; row++) {
      const m = fromM + row * CELL_M;
      road.place(m, place);
      const [dx, dz] = [place.x - this.origin.x, place.z - this.origin.z];
      const [rightX, rightZ] = [Math.cos(place.heading), Math.sin(place.heading)];
      const top = place.y - this.origin.y - DECK_BELOW_M;
      const deep = thick ?? place.y - place.level + WALL_BELOW_M;
      const size = this.theme === "platformer" ? WALL_PICTURE_M : DECK_PICTURE_M;
      const along = (row * CELL_M) / size;
      [-half, -HALF_ROAD_M, HALF_ROAD_M, half].forEach((side, i) => tops.setXYZ(row * 4 + i, dx + rightX * side, top, dz + rightZ * side));
      for (let i = 0; i < 6; i++) {
        const [side, up, face] = DECK_CORNERS[i]!;
        const at = row * 6 + i;
        sides.setXYZ(at, dx + rightX * side * half, top - (up ? 0 : deep), dz + rightZ * side * half);
        normals.setXYZ(at, rightX * face, face === 0 ? -1 : 0, rightZ * face);
        // From the top down, so the pattern starts at the edge of the road.
        uvs.setXY(at, along, face === 0 ? side : up ? 0 : -deep / size);
      }
    }
    for (const one of [tops, sides, uvs, normals]) one.needsUpdate = true;
  }

  /**
   * Writes the ground color into `color`, and the amount of grass into `grassy`: gravel beside the road, rock where it
   * is steep, sand by the sea, otherwise grass.
   */
  private paint(m: number, side: number, above: number, steep: number, scenery: Scenery, before: Scenery, newer: number) {
    const far = Math.abs(side);
    const patch = 0.5 + 0.28 * Math.sin(m * 0.071 + side * 0.19) + 0.22 * Math.sin(m * 0.031 - side * 0.11);
    color.setHex(before.grass).lerp(other.setHex(scenery.grass), newer);
    const bare = before.bare + (scenery.bare - before.bare) * newer;
    const rock = Math.max(ease((steep - 0.42) / 0.35), ease((patch - 1.05 + bare) / 0.25) * Math.min(1, bare * 2.4));
    color.lerp(other.setHex(before.rock).lerp(shade.setHex(scenery.rock), newer), rock);
    grassy = this.theme === "city" || this.theme === "neon" ? 0 : 1 - rock;
    if (DECKS[this.theme]) {
      // The sand where the meadow meets the water. Clouds are brighter than any ground.
      if (this.theme === "kart") color.multiplyScalar(1.45);
      if (this.theme === "platformer") {
        const sand = 1 - ease((above - 0.45) / 0.5);
        color.lerp(SAND, sand);
        grassy *= 1 - sand;
      }
      color.multiplyScalar(0.94 + 0.12 * patch);
      return;
    }
    if (this.theme === "mountain") {
      // Old snow on the high side of the barest stretches.
      if (bare > 0.3) color.lerp(SNOW, ease((far - 55) / 40) * ease((patch - 0.35) / 0.3) * riseAt(m, side, this.phase) * 0.9);
    } else if (this.theme === "coast" && side > 0) {
      const sand = ease((3.4 - above) / 1.6) * (1 - ease((above - 1.6) / 1.5) * rock);
      color.lerp(SAND, sand);
      grassy *= 1 - sand;
      color.lerp(WET, ease((0.55 - above) / 0.5));
    }
    const verge = 1 - ease((far - 5) / 2.6);
    color.lerp(this.theme === "forest" ? EARTH : GRAVEL, verge);
    grassy *= 1 - verge;
    color.multiplyScalar(0.94 + 0.12 * patch);
  }

  private fillFoam(fromM: number, road: Road) {
    const at = attribute(this.foam.geometry, "position");
    const lifts = attribute(this.foam.geometry, "lift");
    for (let row = 0; row < ROWS; row++) {
      const m = fromM + row * CELL_M;
      road.place(m, place);
      const shore = shoreAt(m, this.phase);
      FOAM.forEach((offset, i) => {
        // From the land to the sea, just above both.
        const side = shore + offset;
        lifts.setXY(row * FOAM.length + i, 1, place.level);
        at.setXYZ(
          row * FOAM.length + i, place.x - this.origin.x + Math.cos(place.heading) * side,
          place.level + Math.max(0.06, -offset * 0.065 + 0.05) - this.origin.y, place.z - this.origin.z + Math.sin(place.heading) * side,
        );
      });
    }
    at.needsUpdate = lifts.needsUpdate = true;
  }

  /** Uses the same random numbers for a chunk every time, so Resume finds the same trees (VIEW-13). */
  private choosePlants(seed: number, scenery: Scenery) {
    const random = mulberry(Math.imul(seed ^ 0x51ed27, 31) + this.index * 7919);
    for (const all of this.standing.values()) all.length = 0;
    for (const planting of scenery.plants) {
      const { count, from, to, size, colors, where, inRow, floats, onDeck } = planting;
      const kinds = kindsOf(planting);
      // A count below one means that only some chunks have the plant.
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
        // Beyond this distance the land falls away, because it is the edge of the drawn area.
        let side = isLeft ? -Math.min(far, floats ? far : LAST_M) : Math.min(far, floats ? far : LAST_M);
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
          isOnLand: !floats && !onDeck, isInAir: floats !== undefined,
        });
      }
    }
    for (const [name, mesh] of this.plants) {
      mesh.count = this.standing.get(name)!.length;
      mesh.visible = mesh.count > 0 && (this.hasGrass || !SMALL.has(name));
      if (mesh.instanceColor) mesh.instanceColor.needsUpdate = true;
    }
  }

  /** Chooses the lamps in rows beside the road, for the reflections on a wet road. */
  private chooseLamps() {
    this.lamps.length = 0;
    for (const [name, all] of this.standing) {
      const shine = SHINES[name];
      if (!shine || name === "neonSign") continue;
      all.forEach(({ m, side, size }, i) => {
        const color = new THREE.Color();
        if (name === "lamp") color.copy(WARM);
        else this.plants.get(name)!.getColorAt(i, color);
        this.lamps.push({ m, side: side + Math.sign(side) * shine.z * size, up: shine.y * size, color });
      });
    }
  }

  /** Places rails mostly where the land goes down beside the road. */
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
    spot.set(at.x - this.origin.x + Math.cos(at.heading) * side, at.y - this.origin.y + up, at.z - this.origin.z + Math.sin(at.heading) * side);
    mesh.setMatrixAt(i, matrix.compose(spot, turn.setFromEuler(angles.set(tilt, -at.heading, 0)).multiply(turnedBy.setFromAxisAngle(UP, turned)), scale.set(size, tall, size)));
  }
}

/** The columns of a deck: left or right, top or bottom, and the direction of the face (0 is down). */
const DECK_CORNERS = [[-1, false, -1], [-1, true, -1], [1, true, 1], [1, false, 1], [1, false, 0], [-1, false, 0]] as const;
const shade = new THREE.Color();
let grassy = 0;
const heightOf = (ground: Ground, at: Place) => ground.y * at.y + ground.level * at.level + ground.own;
const attribute = (shape: THREE.BufferGeometry, name: string) => shape.getAttribute(name) as THREE.BufferAttribute;

/** Maps a texture onto a strip that repeats every `long` meters. */
function pictures(shape: THREE.BufferGeometry, across: number[], long: number) {
  const at = new Float32Array(ROWS * across.length * 2);
  for (let row = 0; row < ROWS; row++) across.forEach((u, i) => at.set([u, (row * CELL_M) / long], (row * across.length + i) * 2));
  shape.setAttribute("uv", new THREE.BufferAttribute(at, 2));
}

/** Joins rows of vertices to a surface, without the columns in `gaps`. */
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
