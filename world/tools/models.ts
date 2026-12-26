/** Every model that the view uses, and where it comes from. docs/assets.md lists the packs. */
export interface Source {
  pack: string;
  file: string;
  /** Meters: how long its longest side on the ground is, or how high it is. Packs use units of their own. */
  size: number;
  by?: "ground" | "height";
  /** Quarter turns to the left, so that its front is at -z (a vehicle) or towards the road (+z). */
  turns?: number;
  /** Nodes that are left out. */
  without?: string[];
  /** Keep the wheels as models of their own, so that they can turn. */
  wheels?: boolean;
}

const nature = (file: string, size: number, by: Source["by"] = "height"): Source => ({ pack: "nature", file, size, by });
const farm = (file: string, size: number): Source => ({ pack: "farm", file, size, by: "height" });
const shop = (file: string, size: number): Source => ({ pack: "commercial", file, size, by: "ground" });
const home = (file: string, size: number): Source => ({ pack: "suburban", file, size, by: "ground" });
const toy = (file: string, size: number): Source => ({ pack: "platformer", file, size, by: "height" });

export const MODELS: Record<string, Source> = {
  oak: nature("tree_oak", 9), broadTree: nature("tree_detailed", 8.5), fatTree: nature("tree_fat", 7.5), tallTree: nature("tree_tall", 10),
  tallPine: nature("tree_pineTallA_detailed", 13), roundPine: nature("tree_pineRoundC", 9.5), smallPine: nature("tree_pineDefaultA", 6),
  boulder: nature("stone_largeA", 1.8), slab: nature("stone_largeC", 1.5), tallStone: nature("stone_tallC", 3.4),
  log: nature("log_large", 3.4, "ground"), logStack: nature("log_stackLarge", 3.6, "ground"), stump: nature("stump_oldTall", 1.1),
  mushroom: nature("mushroom_redGroup", 0.7), leafBush: nature("plant_bushDetailed", 1.3), fern: nature("plant_flatTall", 0.9),
  tent: nature("tent_detailedOpen", 2.3), woodFence: nature("fence_simple", 5, "ground"),
  bigBarn: farm("BigBarn", 11), smallBarn: farm("SmallBarn", 7), openBarn: farm("OpenBarn", 7), silo: farm("Silo", 13), siloHouse: farm("Silo_House", 13),
  windmill: farm("TowerWindmill", 15), waterTower: farm("WaterTower", 14), windPump: farm("Windmill", 12),
  shopA: shop("building-a", 14), shopC: shop("building-c", 14), shopE: shop("building-e", 14), shopG: shop("building-g", 14), shopK: shop("building-k", 14), shopN: shop("building-n", 15),
  towerA: shop("building-skyscraper-a", 17), towerB: shop("building-skyscraper-b", 17), towerC: shop("building-skyscraper-c", 17), towerD: shop("building-skyscraper-d", 17), towerE: shop("building-skyscraper-e", 17),
  blockA: shop("low-detail-building-a", 16), blockC: shop("low-detail-building-c", 16), blockF: shop("low-detail-building-f", 16), blockJ: shop("low-detail-building-j", 16), blockM: shop("low-detail-building-m", 16),
  homeA: home("building-type-a", 12), homeC: home("building-type-c", 12), homeF: home("building-type-f", 12), homeK: home("building-type-k", 12), homeR: home("building-type-r", 13),
  streetTree: { pack: "suburban", file: "tree-large", size: 6.5, by: "height" }, planter: { pack: "suburban", file: "planter", size: 3, by: "ground" },
  grassBlock: toy("block-grass-large", 6), tallBlock: toy("block-grass-large-tall", 13), hexBlock: toy("block-grass-hexagon", 6),
  giantFlower: toy("flowers-tall", 6), flowers: toy("flowers", 1.6), giantMushroom: toy("mushrooms", 5), spring: toy("spring", 2.6), toyTree: toy("tree", 6), toyPine: toy("tree-pine", 7), hedge: toy("hedge", 1.8), crate: toy("crate", 1.8), flag: toy("flag", 4.5),
  loop: { pack: "toycar", file: "track-narrow-looping", size: 22, by: "height" },
  grandStand: { pack: "racing", file: "grandStandCovered", size: 16, by: "ground", turns: 2 }, banner: { pack: "racing", file: "bannerTowerRed", size: 9, by: "height" },
  // Vehicles. The front of all of them is at +z in the packs.
  kart: { pack: "car", file: "kart-oobi", size: 2.9, by: "ground", turns: 2, without: ["character"], wheels: true },
  future: { pack: "car", file: "race-future", size: 4.7, by: "ground", turns: 2, wheels: true },
  pickup: { pack: "car", file: "truck", size: 4.9, by: "ground", turns: 2, wheels: true },
  tram: { pack: "train", file: "train-tram-modern", size: 8, by: "ground", turns: 2, without: ["collector"] },
};
