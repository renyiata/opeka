import type { ThemeName, TimeOfDay } from "./messages.ts";

/** What a theme allows (VIEW-12). The app has the same list in ViewFeed.kt. */
export const THEMES: Record<ThemeName, { times: readonly TimeOfDay[] }> = {
  mountain: { times: ["dawn", "midday", "sunset", "night"] },
  coast: { times: ["sunset", "dusk"] },
};

export type PlantName =
  | "pine" | "tree" | "rock" | "grass" | "flower" | "palm" | "bush" | "cypress" | "house" | "chalet" | "parasol";

/** Where a plant stands. `beach` is the sand beside the sea, `land` all else. */
export interface Planting {
  plant: PlantName;
  /** For each 100 m. */
  count: number;
  from: number;
  to: number;
  size: readonly [number, number];
  colors: readonly number[];
  where?: "beach" | "land";
}

/** One of the four kinds of scenery that a long ride passes through (VIEW-11). */
export interface Scenery {
  grass: number;
  rock: number;
  /** 0 to 1: how much of the flat land is bare rock. */
  bare: number;
  plants: readonly Planting[];
}

const GREENS = [0x3f7a4a, 0x356b45, 0x4c8a52, 0x2f6243] as const;
const GOLD = [0xd99a2b, 0xc97f24, 0xe0b040, 0x6f8f3f] as const;
const STONE = [0x8d8982, 0x9b958c, 0x7c7974] as const;
const FLOWERS = [0xf2d14b, 0xe87aa0, 0xf4f1ea, 0x9a7be0] as const;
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
};
