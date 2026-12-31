import type { ThemeName, TimeOfDay, Weather } from "./messages.ts";

/** What a theme allows (VIEW-12). The app has the same list in ViewFeed.kt. */
export const THEMES: Record<ThemeName, { times: readonly TimeOfDay[]; weathers: readonly Weather[] }> = {
  mountain: { times: ["dawn", "midday", "sunset", "night"], weathers: ["clear", "cloudy", "fog", "rain", "snow"] },
  coast: { times: ["sunset", "dusk"], weathers: ["clear", "cloudy", "fog"] },
  forest: { times: ["dawn", "midday", "sunset", "night"], weathers: ["clear", "cloudy", "fog", "rain", "snow"] },
  kart: { times: ["dawn", "midday", "sunset", "night"], weathers: ["clear", "cloudy", "fog", "rain", "snow"] },
  platformer: { times: ["dawn", "midday", "sunset", "night"], weathers: ["clear", "cloudy", "fog", "rain", "snow"] },
  neon: { times: ["night"], weathers: ["clear", "fog", "rain"] },
  city: { times: ["dawn", "midday", "sunset", "night"], weathers: ["clear", "cloudy", "fog", "rain", "snow"] },
  plains: { times: ["dawn", "midday", "sunset", "night"], weathers: ["clear", "cloudy", "fog", "rain", "snow"] },
};

/** Made in plants.ts. */
export type MadeName =
  | "pine" | "tree" | "rock" | "grass" | "flower" | "palm" | "bush" | "cypress" | "house" | "chalet" | "parasol"
  | "lamp" | "neonLamp" | "island" | "cloud" | "neonTower" | "neonSign" | "pylon" | "wheat" | "corn" | "ledge" | "standBase";
/** Models from the asset packs: the names in tools/models.ts. */
export type ModelName =
  | "oak" | "broadTree" | "fatTree" | "tallTree" | "tallPine" | "roundPine" | "smallPine" | "boulder" | "slab" | "tallStone" | "log" | "logStack"
  | "stump" | "mushroom" | "leafBush" | "fern" | "tent" | "woodFence" | "bigBarn" | "smallBarn" | "openBarn" | "silo" | "siloHouse"
  | "windmill" | "waterTower" | "windPump" | "shopA" | "shopC" | "shopE" | "shopG" | "shopK" | "shopN" | "towerA" | "towerB" | "towerC" | "towerD"
  | "towerE" | "blockA" | "blockC" | "blockF" | "blockJ" | "blockM" | "homeA" | "homeC" | "homeF" | "homeK" | "homeR" | "streetTree" | "planter"
  | "grassBlock" | "tallBlock" | "hexBlock" | "giantFlower" | "flowers" | "giantMushroom" | "spring" | "toyTree" | "toyPine" | "hedge" | "crate"
  | "flag" | "loop" | "grandStand" | "banner";
export type PlantName = MadeName | ModelName;

/** Small plants that move in the wind. They are the first to be left out (VIEW-14). */
export const SMALL: ReadonlySet<PlantName> = new Set<PlantName>(["grass", "flower", "wheat", "corn", "fern"]);

/** Where a plant stands. `beach` is the sand beside the sea, and `land` is everything else. */
export interface Planting {
  /** If there is more than one, each place gets one of them. */
  plant: PlantName | readonly PlantName[];
  /** The number for each 100 m. */
  count: number;
  from: number;
  to: number;
  size: readonly [number, number];
  colors: readonly number[];
  where?: "beach" | "land";
  /** In a row along the road and facing it, as houses and lamps do. */
  inRow?: true;
  /** For floating objects: the range of heights above the road, or below it. */
  floats?: readonly [number, number];
  /** On the edge of a raised road and not on the land below. */
  onDeck?: true;
}

/** One of the four kinds of scenery that a long ride passes through (VIEW-11). */
export interface Scenery {
  grass: number;
  rock: number;
  /** The share of the flat land that is bare rock, 0 to 1. */
  bare: number;
  plants: readonly Planting[];
}

const GREENS = [0x3f7a4a, 0x356b45, 0x4c8a52, 0x2f6243] as const;
const GOLD = [0xd99a2b, 0xc97f24, 0xe0b040, 0x6f8f3f] as const;
const STONE = [0x8d8982, 0x9b958c, 0x7c7974] as const;
const FLOWERS = [0xf2d14b, 0xe87aa0, 0xf4f1ea, 0x9a7be0] as const;
const WHITE = [0xffffff] as const;
const LEAVES = [0x7dbb55, 0x6aa84a, 0x93c460, 0x5b9642] as const;
const NEEDLES = [0x5c9a62, 0x4c8a58, 0x6aa66a] as const;
const AUTUMN = [0xe0a03a, 0xd97f34, 0xc9b045, 0x9ab050] as const;
const SHOPS = ["shopA", "shopC", "shopE", "shopG", "shopK", "shopN"] as const;
const TOWERS = ["towerA", "towerB", "towerC", "towerD", "towerE"] as const;
const BLOCKS = ["blockA", "blockC", "blockF", "blockJ", "blockM"] as const;
const HOMES = ["homeA", "homeC", "homeF", "homeK", "homeR"] as const;
const WALLS = [0xffffff, 0xf3dcc4, 0xe6c3ae, 0xd5dbe2, 0xf0e4c8] as const;
const STEEL = [0x4a4f78, 0x3a4066, 0x5a4a80, 0x34506e] as const;
const ROOFS = [0xffffff, 0xffe9d2, 0xf7d9c0] as const;
const PALMS = [0xffffff, 0xe6f5c8, 0xd8eec0] as const;

export const SCENERY: Record<ThemeName, readonly [Scenery, Scenery, Scenery, Scenery]> = {
  mountain: [
    {
      grass: 0x5c8a45, rock: 0x857f76, bare: 0.05,
      plants: [
        { plant: "pine", count: 58, from: 13, to: 118, size: [0.8, 1.7], colors: GREENS },
        { plant: "rock", count: 10, from: 9, to: 80, size: [0.4, 1.6], colors: STONE },
        { plant: "grass", count: 110, from: 5.6, to: 26, size: [0.7, 1.5], colors: [0x6f9c48, 0x86ad55, 0x5c8a45] },
      ],
    },
    {
      grass: 0x7d9156, rock: 0x918b84, bare: 0.45,
      plants: [
        { plant: "rock", count: 38, from: 8.5, to: 110, size: [0.5, 3.4], colors: STONE },
        { plant: "pine", count: 12, from: 14, to: 90, size: [0.5, 1], colors: GREENS },
        { plant: "grass", count: 70, from: 5.6, to: 24, size: [0.6, 1.1], colors: [0x9aa35c, 0x8a9a55] },
      ],
    },
    {
      grass: 0x73a843, rock: 0x8f8778, bare: 0,
      plants: [
        { plant: "tree", count: 17, from: 14, to: 110, size: [0.9, 1.7], colors: [0x6aa84a, 0x5b9642, 0x83b650] },
        { plant: "chalet", count: 1, from: 28, to: 62, size: [1, 1.25], colors: [0xffffff] },
        { plant: "flower", count: 70, from: 5.8, to: 30, size: [0.8, 1.4], colors: FLOWERS },
        { plant: "grass", count: 100, from: 5.6, to: 28, size: [0.8, 1.5], colors: [0x86b84c, 0x74a843] },
        { plant: "rock", count: 5, from: 10, to: 80, size: [0.4, 1.1], colors: STONE },
      ],
    },
    {
      grass: 0x94934a, rock: 0x8a7d6e, bare: 0.1,
      plants: [
        { plant: "tree", count: 30, from: 13, to: 115, size: [0.8, 1.6], colors: GOLD },
        { plant: "pine", count: 22, from: 15, to: 118, size: [0.8, 1.6], colors: GREENS },
        { plant: "rock", count: 10, from: 9, to: 80, size: [0.4, 1.8], colors: STONE },
        { plant: "grass", count: 90, from: 5.6, to: 26, size: [0.7, 1.4], colors: [0xb0a04e, 0x94934a, 0xc2a955] },
      ],
    },
  ],
  coast: [
    {
      grass: 0x86a653, rock: 0xb08763, bare: 0,
      plants: [
        { plant: "palm", count: 15, from: 9, to: 46, size: [0.85, 1.35], colors: PALMS, where: "land" },
        { plant: "palm", count: 5, from: 8, to: 14, size: [0.8, 1.2], colors: PALMS, where: "beach" },
        { plant: "parasol", count: 7, from: 4, to: 11, size: [0.9, 1.1], colors: [0xffffff, 0xfff0c8, 0xd6f3ff], where: "beach" },
        { plant: "bush", count: 24, from: 8, to: 90, size: [0.6, 1.5], colors: [0x6d9a4c, 0x82ab50, 0xd46a8c], where: "land" },
        { plant: "grass", count: 90, from: 5.6, to: 26, size: [0.7, 1.4], colors: [0x9db95c, 0xb6c56a], where: "land" },
      ],
    },
    {
      grass: 0xa8a45c, rock: 0xb98f66, bare: 0.1,
      plants: [
        { plant: "cypress", count: 16, from: 15, to: 100, size: [0.8, 1.5], colors: [0x4a7a48, 0x3f6d42], where: "land" },
        { plant: "bush", count: 34, from: 8, to: 100, size: [0.5, 1.3], colors: [0x7d9450, 0x9aa05a, 0x67834a], where: "land" },
        { plant: "rock", count: 14, from: 8.5, to: 80, size: [0.4, 1.8], colors: [0xc09a74, 0xb08763] },
        { plant: "grass", count: 90, from: 5.6, to: 26, size: [0.7, 1.4], colors: [0xc4b468, 0xaaa85c], where: "land" },
      ],
    },
    {
      grass: 0x94ab5a, rock: 0xb48c68, bare: 0,
      plants: [
        { plant: "house", count: 7, from: 24, to: 98, size: [0.9, 1.5], colors: ROOFS, where: "land" },
        { plant: "cypress", count: 9, from: 15, to: 90, size: [0.8, 1.3], colors: [0x4a7a48, 0x3f6d42], where: "land" },
        { plant: "palm", count: 9, from: 8.5, to: 26, size: [0.9, 1.3], colors: PALMS, where: "land" },
        { plant: "parasol", count: 5, from: 4, to: 11, size: [0.9, 1.1], colors: [0xffffff, 0xffd9d0], where: "beach" },
        { plant: "bush", count: 22, from: 8, to: 80, size: [0.6, 1.4], colors: [0xd46a8c, 0x7da04c, 0xe08fb0], where: "land" },
        { plant: "grass", count: 60, from: 5.6, to: 24, size: [0.7, 1.2], colors: [0xa6b860], where: "land" },
      ],
    },
    {
      grass: 0x7f9a55, rock: 0xa57c5c, bare: 0.35,
      plants: [
        { plant: "rock", count: 34, from: 8.5, to: 112, size: [0.5, 3.2], colors: [0xb98f6c, 0xa57c5c, 0xc7a480] },
        { plant: "tree", count: 14, from: 12, to: 100, size: [0.8, 1.4], colors: [0x5f8a4a, 0x527a44], where: "land" },
        { plant: "bush", count: 20, from: 8, to: 90, size: [0.5, 1.2], colors: [0x74904e, 0x8a9c58], where: "land" },
        { plant: "grass", count: 80, from: 5.6, to: 26, size: [0.7, 1.4], colors: [0xa3ad60, 0x8c9e58], where: "land" },
      ],
    },
  ],
  forest: [
    // Tall pines
    {
      grass: 0x55803f, rock: 0x7d776c, bare: 0,
      plants: [
        { plant: ["tallPine", "roundPine", "smallPine"], count: 62, from: 9.5, to: 112, size: [0.8, 1.45], colors: NEEDLES },
        { plant: "fern", count: 46, from: 5.8, to: 34, size: [0.7, 1.3], colors: [0x78ad50, 0x5f9447] },
        { plant: ["log", "stump"], count: 3, from: 8, to: 24, size: [0.8, 1.2], colors: WHITE },
        { plant: "mushroom", count: 5, from: 6, to: 14, size: [0.8, 1.5], colors: WHITE },
        { plant: "boulder", count: 3, from: 10, to: 60, size: [0.4, 1], colors: STONE },
        { plant: "grass", count: 80, from: 5.6, to: 26, size: [0.7, 1.3], colors: [0x6c9a48, 0x5a8540] },
      ],
    },
    // Broad old trees
    {
      grass: 0x639243, rock: 0x7d776c, bare: 0,
      plants: [
        { plant: ["oak", "broadTree", "fatTree"], count: 44, from: 10, to: 112, size: [0.85, 1.5], colors: LEAVES },
        { plant: "leafBush", count: 16, from: 7, to: 50, size: [0.8, 1.5], colors: WHITE },
        { plant: "flower", count: 40, from: 5.8, to: 26, size: [0.8, 1.3], colors: FLOWERS },
        { plant: "log", count: 2, from: 9, to: 24, size: [0.9, 1.3], colors: WHITE },
        { plant: "grass", count: 90, from: 5.6, to: 26, size: [0.7, 1.4], colors: [0x77a94c, 0x659845] },
      ],
    },
    // A clearing with felled wood and tents
    {
      grass: 0x7da34c, rock: 0x8a7d6c, bare: 0.08,
      plants: [
        { plant: ["roundPine", "oak"], count: 24, from: 26, to: 115, size: [0.9, 1.5], colors: NEEDLES },
        { plant: "logStack", count: 2, from: 9, to: 18, size: [0.9, 1.3], colors: WHITE },
        { plant: "stump", count: 8, from: 8, to: 40, size: [0.8, 1.3], colors: WHITE },
        { plant: "tent", count: 1, from: 13, to: 24, size: [1, 1.2], colors: [0xffffff, 0xffd98a, 0x9fc4ff] },
        { plant: "woodFence", count: 14, from: 7.5, to: 7.5, size: [1, 1], colors: WHITE, inRow: true },
        { plant: "flower", count: 60, from: 8, to: 34, size: [0.8, 1.4], colors: FLOWERS },
        { plant: "grass", count: 90, from: 5.6, to: 28, size: [0.8, 1.5], colors: [0x8fb552, 0x7da34c] },
      ],
    },
    // Autumn among stones
    {
      grass: 0x9a8f49, rock: 0x847c72, bare: 0.15,
      plants: [
        { plant: ["oak", "tallTree", "broadTree"], count: 40, from: 10, to: 112, size: [0.8, 1.4], colors: AUTUMN },
        { plant: "roundPine", count: 12, from: 14, to: 112, size: [0.9, 1.4], colors: NEEDLES },
        { plant: ["boulder", "slab", "tallStone"], count: 9, from: 9, to: 80, size: [0.5, 1.4], colors: STONE },
        { plant: "grass", count: 90, from: 5.6, to: 26, size: [0.7, 1.4], colors: [0xb59c4c, 0xa08a48] },
      ],
    },
  ],
  // The land is a sea of clouds far below, so only floating objects are near.
  kart: [
    // Islands with trees
    {
      grass: 0xf4f7ff, rock: 0xdfe8fb, bare: 0,
      plants: [
        { plant: "island", count: 5, from: 16, to: 95, size: [0.6, 1.7], colors: [0xffffff, 0xf4ffe0], floats: [-9, 7] },
        { plant: "cloud", count: 5, from: 24, to: 115, size: [0.8, 2], colors: WHITE, floats: [-10, 22] },
        { plant: "banner", count: 2, from: 7.4, to: 7.4, size: [0.9, 0.9], colors: [0xffffff, 0xfff0a0], floats: [-0.5, -0.5], inRow: true },
        { plant: "ledge", count: 2, from: 7.4, to: 7.4, size: [1, 1], colors: WHITE, floats: [-0.5, -0.5], inRow: true },
      ],
    },
    // A racing park
    {
      grass: 0xf4f7ff, rock: 0xdfe8fb, bare: 0,
      plants: [
        { plant: "grandStand", count: 2, from: 17, to: 17, size: [0.8, 0.8], colors: WHITE, floats: [-1.6, -1.6], inRow: true },
        { plant: "banner", count: 4, from: 7.4, to: 7.4, size: [0.9, 0.9], colors: [0xffffff, 0x9fd0ff, 0xfff0a0], floats: [-0.5, -0.5], inRow: true },
        { plant: "island", count: 3, from: 34, to: 95, size: [0.8, 1.8], colors: WHITE, floats: [-9, 5] },
        { plant: "cloud", count: 4, from: 30, to: 115, size: [0.8, 2], colors: WHITE, floats: [-10, 20] },
        { plant: "standBase", count: 2, from: 17, to: 17, size: [1, 1], colors: WHITE, floats: [-1.6, -1.6], inRow: true },
        { plant: "ledge", count: 4, from: 7.4, to: 7.4, size: [1, 1], colors: WHITE, floats: [-0.5, -0.5], inRow: true },
      ],
    },
    // High among the clouds
    {
      grass: 0xfff4fa, rock: 0xf6dcec, bare: 0,
      plants: [
        { plant: "cloud", count: 14, from: 12, to: 110, size: [0.6, 2.2], colors: [0xffffff, 0xffe9f4, 0xe8f0ff], floats: [-12, 16] },
        { plant: "island", count: 2, from: 26, to: 95, size: [0.6, 1.3], colors: [0xffffff], floats: [-7, 8] },
        { plant: "flag", count: 8, from: 6, to: 6, size: [0.8, 0.8], colors: WHITE, floats: [-0.5, -0.5], inRow: true },
        { plant: "ledge", count: 8, from: 6, to: 6, size: [0.45, 0.45], colors: WHITE, floats: [-0.5, -0.5], inRow: true },
      ],
    },
    // Loops of track
    {
      grass: 0xf1f8ff, rock: 0xd8e8fb, bare: 0,
      plants: [
        { plant: "loop", count: 1, from: 24, to: 46, size: [0.9, 1.3], colors: [0xffffff, 0xffe07a, 0xb0d8ff], floats: [-8, -3] },
        { plant: "island", count: 4, from: 20, to: 95, size: [0.6, 1.5], colors: WHITE, floats: [-9, 6] },
        { plant: "cloud", count: 4, from: 24, to: 115, size: [0.8, 1.8], colors: WHITE, floats: [-10, 20] },
        { plant: "flag", count: 6, from: 6, to: 6, size: [0.8, 0.8], colors: WHITE, floats: [-0.5, -0.5], inRow: true },
        { plant: "ledge", count: 6, from: 6, to: 6, size: [0.45, 0.45], colors: WHITE, floats: [-0.5, -0.5], inRow: true },
      ],
    },
  ],
  platformer: [
    // Giant flowers
    {
      grass: 0x62c06a, rock: 0xc78a56, bare: 0,
      plants: [
        { plant: "giantFlower", count: 9, from: 12, to: 60, size: [0.8, 1.7], colors: [0xffffff, 0xffe7a8, 0xd9c8ff] },
        { plant: ["grassBlock", "hexBlock"], count: 5, from: 24, to: 100, size: [0.8, 1.7], colors: WHITE },
        { plant: "flowers", count: 6, from: 10, to: 40, size: [0.5, 0.9], colors: WHITE },
        { plant: "hedge", count: 6, from: 7.6, to: 7.6, size: [0.7, 0.7], colors: WHITE, inRow: true, onDeck: true },
        { plant: "flower", count: 40, from: 4.9, to: 8.4, size: [0.8, 1.2], colors: FLOWERS, onDeck: true },
      ],
    },
    // Stacked cliffs
    {
      grass: 0x58b765, rock: 0xc78a56, bare: 0,
      plants: [
        { plant: ["tallBlock", "grassBlock", "hexBlock"], count: 13, from: 20, to: 112, size: [0.8, 2.2], colors: [0xffffff, 0xffeccc] },
        { plant: "toyPine", count: 12, from: 12, to: 60, size: [0.8, 1.4], colors: WHITE },
        { plant: "crate", count: 5, from: 7.4, to: 7.6, size: [0.7, 0.9], colors: WHITE, onDeck: true },
        { plant: "grass", count: 40, from: 4.8, to: 8.4, size: [0.7, 1], colors: [0x6fd070, 0x58b765], onDeck: true },
      ],
    },
    // Springs and mushrooms
    {
      grass: 0x74c662, rock: 0xc78a56, bare: 0,
      plants: [
        { plant: "giantMushroom", count: 8, from: 13, to: 70, size: [0.8, 1.8], colors: [0xffffff, 0xffe0a0, 0xc8d8ff] },
        { plant: "spring", count: 4, from: 7.2, to: 7.2, size: [0.55, 0.55], colors: WHITE, inRow: true, onDeck: true },
        { plant: "spring", count: 4, from: 15, to: 50, size: [1.2, 2], colors: WHITE },
        { plant: ["grassBlock", "hexBlock"], count: 4, from: 30, to: 100, size: [0.8, 1.6], colors: WHITE },
        { plant: "flower", count: 40, from: 4.9, to: 8.4, size: [0.8, 1.2], colors: FLOWERS, onDeck: true },
      ],
    },
    // Loops that are only scenery
    {
      grass: 0x66bd74, rock: 0xc78a56, bare: 0,
      plants: [
        { plant: "loop", count: 1, from: 26, to: 48, size: [0.8, 1.2], colors: [0xffffff, 0xa8d4ff] },
        { plant: "toyTree", count: 14, from: 12, to: 66, size: [0.8, 1.6], colors: WHITE },
        { plant: "hexBlock", count: 5, from: 24, to: 100, size: [0.9, 1.8], colors: WHITE },
        { plant: "flag", count: 6, from: 7.6, to: 7.6, size: [0.7, 0.7], colors: WHITE, inRow: true, onDeck: true },
        { plant: "grass", count: 40, from: 4.8, to: 8.4, size: [0.7, 1], colors: [0x6fd070, 0x58b765], onDeck: true },
      ],
    },
  ],
  neon: [
    // Canyon of towers
    {
      grass: 0x14142a, rock: 0x1c1a36, bare: 0,
      plants: [
        { plant: ["neonTower", ...BLOCKS], count: 12, from: 21, to: 24, size: [0.9, 1.2], colors: STEEL, inRow: true },
        { plant: ["neonTower", ...BLOCKS], count: 16, from: 48, to: 112, size: [1, 1.9], colors: STEEL },
        { plant: "neonSign", count: 5, from: 11, to: 13, size: [0.9, 1.3], colors: [0xff3fa8, 0x37e6ff, 0xffc53d, 0x9a6bff] },
        { plant: "neonLamp", count: 8, from: 5.5, to: 5.5, size: [1, 1], colors: [0x37e6ff, 0xff4fb4], inRow: true, onDeck: true },
      ],
    },
    // Low quarter with many signs
    {
      grass: 0x161226, rock: 0x201832, bare: 0,
      plants: [
        { plant: SHOPS, count: 12, from: 19, to: 21, size: [0.9, 1.15], colors: STEEL, inRow: true },
        { plant: "neonSign", count: 12, from: 9.5, to: 13, size: [0.8, 1.4], colors: [0xff3fa8, 0x37e6ff, 0xffc53d, 0x7dff8a, 0xff6a3d] },
        { plant: ["neonTower", ...BLOCKS], count: 14, from: 50, to: 112, size: [1, 1.7], colors: STEEL },
        { plant: "neonLamp", count: 8, from: 5.5, to: 5.5, size: [1, 1], colors: [0xffc53d, 0xff4fb4], inRow: true, onDeck: true },
      ],
    },
    // Glass towers
    {
      grass: 0x101a2e, rock: 0x16243c, bare: 0,
      plants: [
        { plant: TOWERS, count: 10, from: 22, to: 26, size: [0.9, 1.2], colors: [0x5c6fa0, 0x46608c, 0x6a5fa0], inRow: true },
        { plant: "neonTower", count: 14, from: 52, to: 112, size: [1, 2], colors: STEEL },
        { plant: "pylon", count: 8, from: 6.6, to: 6.6, size: [1, 1], colors: [0x37e6ff, 0x8f7bff], inRow: true, onDeck: true },
      ],
    },
    // The open edge of the city
    {
      grass: 0x0d1428, rock: 0x141d38, bare: 0,
      plants: [
        { plant: ["neonTower", ...BLOCKS], count: 9, from: 40, to: 112, size: [0.8, 2.1], colors: STEEL },
        { plant: "pylon", count: 12, from: 6.6, to: 6.6, size: [1, 1], colors: [0xff4fb4, 0x37e6ff], inRow: true, onDeck: true },
        { plant: "neonSign", count: 3, from: 14, to: 24, size: [1.4, 2], colors: [0xff3fa8, 0x37e6ff, 0xffc53d] },
      ],
    },
  ],
  city: [
    // Downtown
    {
      grass: 0x9a978f, rock: 0x87847d, bare: 0,
      plants: [
        { plant: TOWERS, count: 10, from: 25, to: 28, size: [0.9, 1.15], colors: WALLS, inRow: true },
        { plant: BLOCKS, count: 14, from: 50, to: 112, size: [0.8, 1.4], colors: [0xd8d4cc, 0xc4c8d0, 0xe0cdb8] },
        { plant: "streetTree", count: 12, from: 9.5, to: 9.5, size: [0.8, 1.1], colors: WHITE, inRow: true },
        { plant: "lamp", count: 6, from: 5.5, to: 5.5, size: [1, 1], colors: WHITE, inRow: true, onDeck: true },
      ],
    },
    // Shops
    {
      grass: 0xa39c90, rock: 0x8f887c, bare: 0,
      plants: [
        { plant: SHOPS, count: 12, from: 18, to: 20, size: [0.9, 1.1], colors: WALLS, inRow: true },
        { plant: [...SHOPS, "towerA"], count: 12, from: 42, to: 105, size: [0.9, 1.3], colors: WALLS },
        { plant: "planter", count: 8, from: 9, to: 9, size: [0.8, 0.8], colors: WHITE, inRow: true },
        { plant: "streetTree", count: 10, from: 10.5, to: 10.5, size: [0.8, 1.2], colors: WHITE, inRow: true },
        { plant: "lamp", count: 6, from: 5.5, to: 5.5, size: [1, 1], colors: WHITE, inRow: true, onDeck: true },
      ],
    },
    // Houses with gardens
    {
      grass: 0x86ad5c, rock: 0x8f887c, bare: 0,
      plants: [
        { plant: HOMES, count: 10, from: 19, to: 22, size: [0.9, 1.1], colors: WALLS, inRow: true },
        { plant: HOMES, count: 5, from: 45, to: 105, size: [0.9, 1.1], colors: WALLS },
        { plant: ["oak", "fatTree"], count: 14, from: 11, to: 105, size: [0.6, 1], colors: LEAVES },
        { plant: "bush", count: 14, from: 8.5, to: 30, size: [0.6, 1.1], colors: [0x7aa852, 0x8db85c, 0xd98aa6] },
        { plant: "lamp", count: 4, from: 5.5, to: 5.5, size: [1, 1], colors: WHITE, inRow: true, onDeck: true },
      ],
    },
    // A park, with the towers behind it
    {
      grass: 0x7fb055, rock: 0x8f887c, bare: 0,
      plants: [
        { plant: ["oak", "broadTree", "fatTree"], count: 30, from: 10, to: 74, size: [0.7, 1.25], colors: LEAVES },
        { plant: "flower", count: 60, from: 7, to: 30, size: [0.8, 1.4], colors: FLOWERS },
        { plant: BLOCKS, count: 9, from: 92, to: 116, size: [0.9, 1.5], colors: [0xd8d4cc, 0xc4c8d0, 0xe0cdb8] },
        { plant: "lamp", count: 6, from: 5.5, to: 5.5, size: [1, 1], colors: WHITE, inRow: true, onDeck: true },
      ],
    },
  ],
  plains: [
    // Wheat
    {
      grass: 0xc9ab54, rock: 0xa08a5e, bare: 0,
      plants: [
        { plant: "wheat", count: 900, from: 7.8, to: 46, size: [0.9, 1.35], colors: [0xf0cf74, 0xe2bd5e, 0xf5da8c] },
        { plant: ["silo", "siloHouse", "waterTower"], count: 0.35, from: 40, to: 90, size: [0.9, 1.1], colors: WHITE },
        { plant: "oak", count: 2, from: 40, to: 115, size: [0.9, 1.4], colors: LEAVES },
        { plant: "grass", count: 110, from: 5.6, to: 9.5, size: [0.8, 1.6], colors: [0xb8b45a, 0xa3a650] },
      ],
    },
    // Open grass
    {
      grass: 0x97b356, rock: 0xa08a5e, bare: 0,
      plants: [
        { plant: "grass", count: 330, from: 5.6, to: 60, size: [0.9, 1.9], colors: [0xa9c462, 0x97b356, 0xc3cc72, 0x86a64e] },
        { plant: "flower", count: 40, from: 6, to: 40, size: [0.9, 1.4], colors: FLOWERS },
        { plant: ["windmill", "windPump"], count: 0.4, from: 32, to: 80, size: [0.9, 1.1], colors: WHITE },
        { plant: "oak", count: 1.5, from: 30, to: 115, size: [1, 1.6], colors: LEAVES },
        { plant: "woodFence", count: 20, from: 8.5, to: 8.5, size: [1, 1], colors: WHITE, inRow: true },
      ],
    },
    // Farms
    {
      grass: 0x8fae52, rock: 0xa08a5e, bare: 0.05,
      plants: [
        { plant: ["bigBarn", "smallBarn", "openBarn"], count: 1.2, from: 26, to: 52, size: [1, 1.25], colors: WHITE },
        { plant: ["silo", "siloHouse", "windPump", "waterTower"], count: 1, from: 40, to: 72, size: [0.9, 1.1], colors: WHITE },
        { plant: "woodFence", count: 40, from: 8.5, to: 8.5, size: [1, 1], colors: WHITE, inRow: true },
        { plant: ["oak", "fatTree"], count: 5, from: 18, to: 115, size: [0.8, 1.3], colors: LEAVES },
        { plant: "grass", count: 190, from: 5.6, to: 44, size: [0.8, 1.6], colors: [0xa2bf5c, 0x8fae52, 0xb4c668] },
      ],
    },
    // Corn
    {
      grass: 0x8ca04a, rock: 0x94815a, bare: 0,
      plants: [
        { plant: "corn", count: 420, from: 8.5, to: 34, size: [0.85, 1.2], colors: [0xffffff, 0xe8f4c8] },
        { plant: ["smallBarn", "openBarn", "silo"], count: 0.5, from: 48, to: 90, size: [1, 1.2], colors: WHITE },
        { plant: "tallTree", count: 6, from: 60, to: 80, size: [0.9, 1.4], colors: LEAVES, inRow: true },
        { plant: "grass", count: 110, from: 5.6, to: 9.5, size: [0.8, 1.5], colors: [0xa6b858, 0x8ca04a] },
      ],
    },
  ],
};
