import * as THREE from "three";
import { type Air, inAir, newAir } from "./air.ts";
import type { SoftStrength } from "./soft.ts";
import { LAND_PICTURE_M } from "./textures.ts";

/** Shared uniforms for the wind, light and weather on everything beside the road. */
export interface Surroundings extends SoftStrength {
  air: Air;
  /** 0 or 1, to measure their cost: ambient occlusion, and the ground texture. */
  corners: { value: number };
  ground: { value: number };
  /** 1: the land is a sea of clouds. */
  clouds: { value: number };
  seconds: { value: number };
  /** 0 by day, 1 at night: how much light comes from windows and lamps. */
  night: { value: number };
  /** 0: warm windows. 1: windows in many colors, for the neon city. */
  neon: { value: number };
  /** The brightness of the day, for clouds. */
  brightness: { value: number };
  /** 0 or 1: snow lies on all surfaces that face up. */
  snow: { value: number };
  /** 0 or 1: the road is dark and reflects. */
  wet: { value: number };
  /** The sky colors that a wet road reflects, low and high, and the strength of the lamp reflections. */
  sheen: { value: THREE.Color };
  skyTop: { value: THREE.Color };
  streaks: { value: number };
  /** The lamps ahead: their position relative to the vehicle, their height above the road, and their colors. */
  lampAt: { value: THREE.Vector4[] };
  lampTint: { value: THREE.Color[] };
  /** The direction of the vehicle, and the distance it has traveled. */
  bearing: { value: THREE.Vector3 };
  /** 0 or 1: the road is a dirt track. */
  mud: { value: number };
  /** The land texture, for the edges of a dirt track. */
  soil: { value: THREE.Texture | null };
  /** The current height of the sea and the distant land. */
  tide: { value: number };
  /** A texture with random numbers, see diceTable. */
  dice: { value: THREE.Texture };
}
/** The most lamps that a wet road reflects at once. */
export const LAMPS = 12;

/**
 * Lifts vertices on the land. Every vertex was calculated with the height that the sea has when the vehicle gets there.
 * `lift` is how much it follows the sea, and that value times the height it was calculated with. So the shore meets the
 * sea everywhere, however the road climbs.
 */
const LIFT = "(lift.x * tide - lift.y)";
const LIFT_PARS = "attribute vec2 lift; uniform float tide;";

export const newSurroundings = (): Surroundings => ({
  seconds: { value: 0 }, night: { value: 0 }, neon: { value: 0 }, brightness: { value: 1 },
  snow: { value: 0 }, wet: { value: 0 }, sheen: { value: new THREE.Color() }, skyTop: { value: new THREE.Color() }, streaks: { value: 0 },
  lampAt: { value: Array.from({ length: LAMPS }, () => new THREE.Vector4()) }, lampTint: { value: Array.from({ length: LAMPS }, () => new THREE.Color(0)) },
  bearing: { value: new THREE.Vector3(0, -1, 0) }, mud: { value: 0 }, soil: { value: null }, tide: { value: 0 }, dice: { value: diceTable() },
  air: newAir(), corners: { value: 1 }, ground: { value: 1 }, clouds: { value: 0 }, shade: { value: 1 }, shine: { value: 1 },
});

/** The color of snow. A little blue, and not so bright that the panels over it are hard to read (VIEW-8). */
const WHITE = "vec3(0.78, 0.83, 0.90)";

/**
 * One material for everything beside the road, with vertex colors. Each vertex also has four extra numbers (`extra`):
 * the light (1 a window pane, 0.75 a lamp, 0.5 a plain wall on which rows of windows are drawn here, 0.2 a cloud), the
 * number of the pane or the row of windows, the ambient occlusion, and the column of windows. So a tall building needs
 * only a few triangles.
 */
export function standingMaterial(around: Surroundings) {
  const material = new THREE.MeshLambertMaterial({ vertexColors: true, side: THREE.DoubleSide });
  material.onBeforeCompile = (shader) => {
    Object.assign(shader.uniforms, { tide: around.tide, night: around.night, neon: around.neon, brightness: around.brightness, snow: around.snow, wet: around.wet, corners: around.corners });
    shader.vertexShader = shader.vertexShader
      .replace("#include <common>", "#include <common>\nattribute vec4 extra; varying vec4 vExtra; varying float vTall; varying vec3 vFace; varying vec3 vOwn; varying float vSeed; " + LIFT_PARS)
      .replace("#include <begin_vertex>", `#include <begin_vertex>
        vExtra = extra; vFace = normal; vOwn = position; vTall = position.y; vSeed = 0.0;
        #ifdef USE_INSTANCING
          vTall *= length(instanceMatrix[1].xyz);
          transformed.y += ${LIFT} / length(instanceMatrix[1].xyz);
          vSeed = floor(instanceMatrix[3].x * 3.0) + floor(instanceMatrix[3].z * 5.0);
        #endif`);
    shader.fragmentShader = shader.fragmentShader
      .replace("#include <common>", `#include <common>
        uniform float night; uniform float neon; uniform float brightness; uniform float snow; uniform float wet; uniform float corners;
        varying vec4 vExtra; varying float vTall; varying vec3 vFace; varying vec3 vOwn; varying float vSeed;
        float chance(vec2 at) { return fract(sin(dot(mod(at, 289.0), vec2(12.9898, 78.233))) * 43758.5453); }
        // The light of one window. Dark, dim, medium or bright. The whole building has one color, and a few of its windows another.
        vec3 lightOf(vec2 cell, float seed, vec3 bright) {
          float luck = chance(cell + seed);
          float own = fract(luck * 7.0);
          float isLit = luck < 0.52 ? 0.0 : luck < 0.68 ? 0.3 : luck < 0.85 ? 0.62 : 1.0;
          vec3 warm = mix(vec3(0.72, 0.42, 0.17), vec3(0.8, 0.62, 0.38), own);
          // Dim ones are violet or blue. A darker yellow would be brown.
          vec3 dusk = own < 0.5 ? vec3(0.55, 0.16, 0.95) : vec3(0.12, 0.38, 0.95);
          return mix(warm, isLit > 0.9 ? (fract(luck * 13.0) > 0.9 ? bright.gbr : bright) : dusk, neon) * isLit;
        }`)
      .replace("#include <color_fragment>", `#include <color_fragment>
        vec3 shining = vec3(0.0);
        float vGlow = vExtra.x;
        // Soft shadows in corners, under eaves and where a thing meets the ground.
        if (vGlow < 0.1 || (vGlow > 0.4 && vGlow < 0.6) || vGlow > 0.9) {
          float foot = step(-0.3, vTall) * 0.26 * exp(-max(vTall, 0.0) / 1.1);
          diffuseColor.rgb *= 1.0 - corners * (1.0 - (1.0 - 0.62 * vExtra.z) * (1.0 - foot));
        }
        if (vGlow < 0.1 || (vGlow > 0.4 && vGlow < 0.6)) {
          diffuseColor.rgb *= 1.0 - 0.2 * wet;
          diffuseColor.rgb = mix(diffuseColor.rgb, ${WHITE}, snow * 0.94 * smoothstep(0.03, 0.3, normalize(vFace).y));
        }
        // The same number for the whole building, but not exactly so between its corners.
        float seed = floor(vSeed + 0.5);
        if (vGlow > 0.1 && vGlow < 0.25) shining = diffuseColor.rgb * 0.5 * brightness;
        if (vGlow > 0.25) {
          bool isWall = vGlow < 0.6; bool isLamp = vGlow > 0.6 && vGlow < 0.9;
          vec3 bright = 0.55 + 0.55 * cos(6.2832 * (chance(vec2(seed)) * 0.55 + 0.5 + vec3(0.0, 0.33, 0.62)));
          // What all windows of the building are together, for where they are too small to be told apart.
          vec3 whole = mix(vec3(0.76, 0.52, 0.27) * 0.30, vec3(0.33, 0.27, 0.95) * 0.153 + bright * 0.15, neon);
          if (isLamp) {
            shining = diffuseColor.rgb * 1.6 * night;
          } else if (isWall) {
            vec2 at = vec2(vExtra.w, vExtra.y) * (255.0 / 8.0);
            // Which side of the building this is, from the flat face and not from its smoothed corners.
            vec3 face = normalize(cross(dFdx(vOwn), dFdy(vOwn)));
            vec2 wall = floor(face.xz * 1.4 + 0.5) * 37.0;
            // Several looks for each dot, side by side along its longer way over the wall. So windows seen from the side
            // have their light from far away on, and don't get it only when the camera is near.
            vec2 dx = dFdx(at); vec2 dy = dFdy(at);
            bool isX = dot(dx, dx) > dot(dy, dy);
            vec2 longer = isX ? dx : dy; vec2 other = isX ? dy : dx;
            vec2 blur = max(abs(other) + abs(longer) * 0.25, vec2(0.001));
            float pane = 0.0; vec3 light = vec3(0.0);
            // Near walls need one look only, with its edges as soft as the dot is large.
            bool isNear = max(abs(longer.x), abs(longer.y)) < 0.12;
            if (isNear) blur = max(abs(other) + abs(longer), vec2(0.001));
            float share = isNear ? 1.0 : 0.25;
            for (float look = isNear ? 0.0 : -1.5; look < (isNear ? 0.5 : 2.0); look++) {
              vec2 here = at + longer * look * 0.25;
              vec2 inside = clamp((vec2(0.33, 0.28) - abs(fract(here) - 0.5)) / blur + 0.5, 0.0, 1.0);
              float part = inside.x * inside.y * share;
              pane += part;
              if (part * night > 0.0) light += part * lightOf(floor(here) + wall, seed, bright);
            }
            float small = smoothstep(0.5, 1.6, max(blur.x, blur.y));
            pane = mix(pane, 0.37, small);
            diffuseColor.rgb = mix(diffuseColor.rgb, vec3(0.05, 0.075, 0.11), pane * 0.85);
            shining = mix(light, whole * 0.37, small) * night;
          } else {
            shining = lightOf(vec2(floor(vExtra.y * 255.0 + 0.5), 3.0), seed, bright) * night;
          }
        }`)
      .replace("#include <emissivemap_fragment>", "#include <emissivemap_fragment>\n totalEmissiveRadiance += shining;");
  };
  return inAir(material, around.air);
}

/** Grass and grain in the wind: they move more at the top, and in waves over the land. */
export function swayingMaterial(around: Surroundings) {
  const material = new THREE.MeshLambertMaterial({ vertexColors: true, side: THREE.DoubleSide });
  material.onBeforeCompile = (shader) => {
    Object.assign(shader.uniforms, { tide: around.tide, seconds: around.seconds, snow: around.snow, wet: around.wet });
    shader.vertexShader = shader.vertexShader
      .replace("#include <common>", "#include <common>\nuniform float seconds; varying float vTall; " + LIFT_PARS)
      .replace("#include <begin_vertex>", `#include <begin_vertex>
        vTall = position.y;
        #ifdef USE_INSTANCING
          float gust = seconds * 1.9 - instanceMatrix[3].x * 0.11 - instanceMatrix[3].z * 0.07;
          float bend = 0.10 + 0.13 * sin(gust) + 0.05 * sin(gust * 2.7 + instanceMatrix[3].x);
          transformed.x += bend * position.y * position.y / (0.6 + position.y);
          transformed.z += 0.3 * bend * position.y;
          transformed.y += ${LIFT} / length(instanceMatrix[1].xyz);
        #endif`);
    shader.fragmentShader = shader.fragmentShader
      .replace("#include <common>", "#include <common>\nuniform float snow; uniform float wet; varying float vTall;")
      .replace("#include <color_fragment>", `#include <color_fragment>
        diffuseColor.rgb *= 1.0 - 0.2 * wet;
        // Its feet are in the snow, and some of it lies on the blades.
        diffuseColor.rgb = mix(diffuseColor.rgb, ${WHITE}, snow * (0.35 + 0.6 * (1.0 - smoothstep(0.0, 0.25, vTall))));`);
  };
  return inAir(material, around.air);
}

/** Rain and snow on surfaces with one plain material: the land, rails, the edges of a deck, and the road itself. */
export function weathered<M extends THREE.MeshLambertMaterial>(material: M, around: Surroundings, isRoad = false): M {
  material.onBeforeCompile = (shader) => {
    const { seconds, snow, wet, sheen, skyTop, streaks, neon, ground, clouds, lampAt, lampTint, bearing, mud, soil, tide, dice } = around;
    const isLand = material.vertexColors;
    Object.assign(shader.uniforms, { seconds, snow, wet, sheen, skyTop, streaks, neon, ground, clouds, lampAt, lampTint, bearing, mud, soil, tide, dice });
    shader.vertexShader = shader.vertexShader
      .replace("#include <common>", `#include <common>\nvarying float vUp; ${isRoad ? "attribute vec3 ahead; varying vec3 vAhead;" : isLand ? LIFT_PARS + " varying float vLift;" : ""}`)
      .replace("#include <begin_vertex>", `#include <begin_vertex>\n vUp = normal.y; ${isRoad ? "vAhead = ahead;" : isLand ? `vLift = ${LIFT}; transformed.y += vLift;` : ""}`);
    shader.fragmentShader = shader.fragmentShader
      .replace("#include <common>", `#include <common>
        uniform float seconds; uniform float snow; uniform float wet; uniform vec3 sheen; uniform vec3 skyTop; uniform float streaks; uniform float neon; uniform float ground; uniform float clouds; uniform float mud; varying float vUp;
        ${isRoad ? NOISE : isLand ? "varying float vLift;" : ""}`)
      .replace("#include <color_fragment>", `#include <color_fragment>${isRoad ? ROAD_COLOR : LAND_COLOR}`);
    if (isLand) shader.fragmentShader = shader.fragmentShader.replace("#include <map_fragment>", "").replace("#include <color_fragment>", GROUND);
    if (isRoad) shader.fragmentShader = shader.fragmentShader.replace("#include <opaque_fragment>", `${ROAD_SHINE}\n#include <opaque_fragment>`);
  };
  // Without this key, both kinds would share one shader program.
  material.customProgramCacheKey = () => (isRoad ? "road" : material.vertexColors ? "land" : "plain");
  return inAir(material, around.air);
}

/** The number of cells across and along the road until the random numbers repeat. */
const [DICE_X, DICE_Y] = [128, 32];
/**
 * Random numbers for `cloudy`: for each cell those of its four corners. Calculating them in the shader made it so large
 * that a slow device needed seconds to compile it, and the app froze during that time.
 */
function diceTable() {
  const at = (x: number, y: number) => {
    const value = Math.sin((x % DICE_X) * 12.9898 + (y % DICE_Y) * 78.233) * 43758.5453;
    return Math.round((value - Math.floor(value)) * 255);
  };
  const data = new Uint8Array(DICE_X * DICE_Y * 4);
  for (let y = 0; y < DICE_Y; y++) for (let x = 0; x < DICE_X; x++) data.set([at(x, y), at(x + 1, y), at(x, y + 1), at(x + 1, y + 1)], (y * DICE_X + x) * 4);
  const table = new THREE.DataTexture(data, DICE_X, DICE_Y);
  table.needsUpdate = true;
  return table;
}

/** The road shader has only the parts that this weather and world need. */
export function roadIn(material: THREE.Material, around: Surroundings) {
  const { snow, wet, mud, streaks } = around;
  const needs = { HAS_SNOW: snow.value > 0, HAS_RAIN: wet.value > 0, HAS_MUD: mud.value > 0, HAS_STREAKS: wet.value > 0 && streaks.value > 0 };
  const defines = Object.fromEntries(Object.entries(needs).filter(([, isNeeded]) => isNeeded).map(([name]) => [name, ""]));
  if (Object.keys(defines).join() === Object.keys(material.defines ?? {}).join()) return;
  material.defines = defines;
  material.needsUpdate = true;
}

/** The pattern repeats after 32 cells along the road, which is 100 m, so it has no seams. */
const NOISE = `
  uniform vec4 lampAt[${LAMPS}]; uniform vec3 lampTint[${LAMPS}]; uniform vec3 bearing; uniform sampler2D soil; varying vec3 vAhead;
  uniform sampler2D dice;
  float cloudy(vec2 at) {
    vec2 cell = floor(at); vec2 part = fract(at); part *= part * (3.0 - 2.0 * part);
    // The four corners of the cell, see diceTable.
    vec4 luck = texelFetch(dice, ivec2(cell) & ivec2(${DICE_X - 1}, ${DICE_Y - 1}), 0);
    return mix(mix(luck.x, luck.y, part.x), mix(luck.z, luck.w, part.x), part.y);
  }
  // A ring that runs outward from each drop. at is in meters.
  vec2 rings(vec2 at) {
    vec2 cell = floor(at * 1.28); vec2 part = fract(at * 1.28) - 0.5;
    float own = fract(sin(dot(mod(cell, 128.0), vec2(41.3, 289.1))) * 43758.5453);
    float age = fract(seconds * (0.8 + 0.5 * own) + own * 9.0);
    vec2 from = part - 0.3 * (vec2(own, fract(own * 17.0)) - 0.5);
    float far = length(from);
    float ring = smoothstep(0.09, 0.0, abs(far - 0.42 * age)) * (1.0 - age);
    return from / max(far, 0.01) * ring;
  }`;
/**
 * The land. Its texture has three patterns, see landTexture: grass, bare ground and clouds. The alpha of the vertex
 * color is the amount of grass. Each pattern is sampled twice with different sizes and rotations, so no tiles are
 * visible. Both fit 8 times into 100 m, or there would be seams.
 */
const GROUND = `
  vec2 wide = vec2(vMapUv.x * 0.37 + vMapUv.y * 0.25, vMapUv.y * 0.375 - vMapUv.x * 0.21);
  if (ground < 0.5) {
    diffuseColor.rgb *= vColor.rgb * pow(texture2D(map, vMapUv * 0.5).a, 2.2);
  } else if (clouds > 0.5) {
    float puffs = max(texture2D(map, vMapUv * 0.25).b, texture2D(map, wide).b * 0.8);
    diffuseColor.rgb *= vColor.rgb * mix(vec3(0.42, 0.56, 0.82), vec3(1.0), smoothstep(0.12, 0.74, puffs));
  } else {
    vec3 near = texture2D(map, vMapUv).rgb;
    vec3 far = texture2D(map, wide).rgb;
    float grassy = smoothstep(0.35, 0.65, vColor.a + 0.5 * (near.r - 0.6));
    float fine = mix(near.g, near.r, grassy);
    // Broad patches in two tones.
    float broad = smoothstep(0.42, 0.62, mix(far.g, far.r, grassy));
    vec3 soil = vColor.rgb;
    // Where a climb makes the bank beside the road steep, it is bare rock.
    #ifdef USE_FOG
      if (vLift < -1.0) {
        float up = abs(normalize(cross(dFdx(vHaze), dFdy(vHaze))).y);
        float cliff = (1.0 - smoothstep(0.62, 0.86, up)) * smoothstep(-1.0, -4.0, vLift);
        soil = mix(soil, vec3(0.27, 0.19, 0.13) + 0.25 * soil, 0.85 * cliff);
        fine = mix(fine, near.g, cliff);
      }
    #endif
    diffuseColor.rgb *= soil * fine * (1.06 + 0.32 * broad);
  }`;
const LAND_COLOR = `
  diffuseColor.rgb *= 1.0 - (0.25 + 0.12 * mud) * wet;
  diffuseColor.rgb = mix(diffuseColor.rgb, ${WHITE}, snow * 0.96 * smoothstep(0.55, 0.85, vUp));`;
/**
 * `across` and `along` are in meters. The plow left snow at the edges, and wheels keep two tracks clear. In rain all of
 * the road is dark, and water stands in the dips.
 */
const ROAD_COLOR = `
  float across = (vMapUv.x - 0.5) * 8.0;
  float along = vMapUv.y * 12.5;
  // Only what this world needs, see roadIn.
  float puddle = 0.0;
  float damp = 0.0;
  #if defined(HAS_MUD) || defined(HAS_SNOW)
  float uneven = cloudy(vec2(across * 0.9 + 9.0, vMapUv.y * 4.0));
  #endif
  #ifdef HAS_RAIN
  float dip = 0.72 * cloudy(vec2(across * 0.42 + 3.0, vMapUv.y * 2.0)) + 0.28 * cloudy(vec2(across * 1.6 + 21.0, vMapUv.y * 8.0));
  // The edge of a puddle is sharp, and the ground around it is a little darker.
  float edge = max(fwidth(dip), 0.006);
  puddle = smoothstep(0.61 - edge, 0.61 + edge, dip);
  damp = smoothstep(0.49, 0.61, dip);
  #endif
  #ifdef HAS_MUD
    // Grass between the wheels, in tufts and never as a stripe.
    float tuft = 0.55 * cloudy(vec2(across * 2.6 + 40.0, vMapUv.y * 16.0)) + 0.45 * cloudy(vec2(across * 7.0 + 70.0, vMapUv.y * 48.0));
    float grassy = smoothstep(0.10, 0.30, 0.45 * uneven + 0.8 * tuft - 0.85 * abs(across) - 0.22);
    diffuseColor.rgb = mix(diffuseColor.rgb, vec3(0.115, 0.165, 0.04) * (0.75 + 0.5 * tuft), 0.8 * grassy);
    // Its edges are the ground beside it: the same picture at the same place, see GROUND.
    vec2 at = vec2(across, along) / ${LAND_PICTURE_M.toFixed(4)};
    float broad = smoothstep(0.42, 0.62, texture2D(soil, vec2(at.x * 0.37 + at.y * 0.25, at.y * 0.375 - at.x * 0.21)).g);
    vec3 verge = vec3(0.205, 0.136, 0.065) * texture2D(soil, at).g * (1.06 + 0.32 * broad);
    diffuseColor.rgb = mix(diffuseColor.rgb, verge, smoothstep(2.0, 3.5, abs(across) + 0.9 * (uneven - 0.5)));
    // Wet earth is as dark as the ground beside it, and only a little darker in its ruts.
    float rut = exp(-pow((abs(across) - 1.05) / 0.5, 2.0));
    diffuseColor.rgb *= 1.0 - wet * (0.37 + (0.16 * damp + 0.12 * rut) * (1.0 - smoothstep(2.4, 3.9, abs(across))));
    puddle *= 0.55 * rut;
  #elif defined(HAS_RAIN)
    diffuseColor.rgb *= 1.0 - wet * (0.42 + 0.14 * damp + 0.22 * puddle);
  #endif
  #ifdef HAS_SNOW
  float tracks = exp(-pow((abs(across) - 0.85) / 0.36, 2.0));
  float lying = max(smoothstep(2.5, 3.5, abs(across) + 1.3 * (uneven - 0.5)), 0.42 * uneven * (1.0 - tracks));
  lying = max(lying, mud * (1.0 - smoothstep(0.25, 0.7, abs(across) + 0.5 * (uneven - 0.5))));
  diffuseColor.rgb = mix(diffuseColor.rgb, ${WHITE}, snow * 0.95 * lying);
  #endif`;
/**
 * A cheap reflection instead of a real mirror: the sky, the lamps and the lit walls are looked up where a reflected ray
 * would hit them. It is calculated from the view of the camera and not along the road, so reflections stay upright in a
 * bend. Puddles are smooth. The wet road around them is rough, so its reflections are longer and weaker.
 */
const ROAD_SHINE = `
  #ifdef HAS_RAIN
  {
    float away = length(vHaze);
    vec3 look = vHaze / max(away, 0.001);
    vec2 ahead = normalize(vAhead.xy);
    vec2 drops = puddle * (1.0 - smoothstep(12.0, 40.0, away)) * rings(vec2(across, along));
    // How steeply the ray meets the road, and how high the camera is above it.
    float rise = max(vAhead.z * dot(look.xz, ahead) - look.y, 0.02);
    float eye = max(rise * away, 0.5);
    float flat_ = pow(1.0 - min(rise, 1.0), 5.0);
    float mirror = mix(0.14 + 0.40 * flat_, 0.22 + 0.70 * flat_, puddle) * (1.0 - mud * (0.8 + 0.2 * smoothstep(2.0, 3.4, abs(across))));
    vec3 seen = mix(sheen, skyTop, 0.75 * sqrt(clamp(rise + 0.05 * drops.y, 0.0, 1.0)));
    #ifdef HAS_STREAKS
      float rough = 1.0 - puddle;
      float flatAway = max(length(vHaze.xz), 0.001);
      vec2 way = vHaze.xz / flatAway;
      // The lit buildings: soft patches of light on a wall along each side of the way that the vehicle goes.
      vec2 toRight = vec2(-bearing.y, bearing.x);
      vec2 sideways = vec2(dot(way, toRight), dot(way, bearing.xy));
      float right = sideways.x < 0.0 ? -1.0 : 1.0;
      float wall = 13.0 / max(abs(sideways.x), 0.04);
      float up = rise * max(wall - flatAway, 0.0);
      vec2 spot = vec2(up * 0.22 + 20.0 + right * 9.0, (bearing.z + sideways.y * wall) * 0.32);
      float hue = cloudy(vec2(right * 5.0 + 50.0, spot.y * 0.5));
      vec3 lit = mix(vec3(1.0, 0.72, 0.42), mix(vec3(0.1, 0.55, 1.0), vec3(0.95, 0.2, 0.85), smoothstep(0.35, 0.65, hue)), neon);
      seen += lit * streaks * smoothstep(0.35, 0.85, cloudy(spot)) * exp(-up / 16.0) * exp(-wall / 90.0) * mix(0.8, 0.5, rough);
      // A wet road draws each lamp out into a long, straight, soft light toward the camera.
      vec3 shine = vec3(0.0);
      for (int i = 0; i < ${LAMPS}; i++) {
        if (lampAt[i].w <= 0.0) break;
        vec2 to = lampAt[i].xz - cameraPosition.xz;
        float far = dot(to, way);
        // Most lamps are too far to the side of this dot.
        if (far < 1.0 || far > 150.0 || abs(dot(to, vec2(-way.y, way.x))) > 1.4 + far * 0.06) continue;
        float aside = (dot(to, vec2(-way.y, way.x)) / far + 0.02 * drops.x) / (0.45 / far + 0.006 + 0.012 * rough);
        float along_ = log(flatAway * (eye + lampAt[i].w) / (far * eye)) / (0.24 + 0.3 * rough);
        shine += lampTint[i] * exp(-aside * aside - along_ * along_) * (1.0 - smoothstep(90.0, 150.0, far));
      }
      seen += shine * streaks * mix(1.3, 0.8, rough);
    #endif
    outgoingLight = mix(outgoingLight, seen, wet * mirror);
  }
  #endif`;

/** Shadows are drawn with a depth material of their own, which has to lift the vertices too. */
export function shadowMaterial(around: Surroundings) {
  const material = new THREE.MeshDepthMaterial();
  material.onBeforeCompile = (shader) => {
    shader.uniforms.tide = around.tide;
    shader.vertexShader = shader.vertexShader.replace("#include <common>", `#include <common>\n${LIFT_PARS}`)
      .replace("#include <begin_vertex>", `#include <begin_vertex>\n#ifdef USE_INSTANCING\n transformed.y += ${LIFT} / length(instanceMatrix[1].xyz);\n#endif`);
  };
  return material;
}

/** For a flat strip on the water: the foam. */
export function floating<M extends THREE.Material>(material: M, around: Surroundings): M {
  material.onBeforeCompile = (shader) => {
    shader.uniforms.tide = around.tide;
    shader.vertexShader = shader.vertexShader.replace("#include <common>", `#include <common>\n${LIFT_PARS}`).replace("#include <begin_vertex>", `#include <begin_vertex>\n transformed.y += ${LIFT};`);
  };
  material.customProgramCacheKey = () => "floating";
  return inAir(material, around.air);
}
