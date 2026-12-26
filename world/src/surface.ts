import * as THREE from "three";

/** What moves or shines on the things beside the road, the same for all of them. */
export interface Surroundings {
  seconds: { value: number };
  /** 0 by day, 1 at night: how much light comes from windows and lamps. */
  night: { value: number };
  /** 0: warm windows. 1: many colors, for the neon city. */
  neon: { value: number };
  /** Of the day, for clouds. */
  brightness: { value: number };
  /** 0 or 1: snow lies on all that looks up. */
  snow: { value: number };
  /** 0 or 1: the road is dark and shines. */
  wet: { value: number };
  /** What a wet road shows of the sky, and how much of the lamps beside it. */
  sheen: { value: THREE.Color };
  streaks: { value: number };
}

export const newSurroundings = (): Surroundings => ({
  seconds: { value: 0 }, night: { value: 0 }, neon: { value: 0 }, brightness: { value: 1 },
  snow: { value: 0 }, wet: { value: 0 }, sheen: { value: new THREE.Color() }, streaks: { value: 0 },
});

/** The same white everywhere. A little blue, and not so bright that the panels over it are hard to read (VIEW-8). */
const WHITE = "vec3(0.78, 0.83, 0.90)";

/**
 * One material for all that stands beside the road. Its colors are in the corners. The corners also say what shines:
 * 1 a pane of glass that is lit in some places, 0.75 a lamp, 0.5 a plain wall on which rows of windows are drawn here, 0.2 a cloud,
 * so a tall building costs a few triangles.
 */
export function standingMaterial(around: Surroundings) {
  const material = new THREE.MeshLambertMaterial({ vertexColors: true, side: THREE.DoubleSide });
  material.onBeforeCompile = (shader) => {
    Object.assign(shader.uniforms, { night: around.night, neon: around.neon, brightness: around.brightness, snow: around.snow, wet: around.wet });
    shader.vertexShader = shader.vertexShader
      .replace("#include <common>", "#include <common>\nattribute float glow; varying float vGlow; varying vec3 vSpot; varying vec3 vFace; varying float vSeed;")
      .replace("#include <begin_vertex>", `#include <begin_vertex>
        vGlow = glow; vFace = normal; vSpot = position; vSeed = 0.0;
        #ifdef USE_INSTANCING
          vSpot *= length(instanceMatrix[1].xyz);
          vSeed = floor(instanceMatrix[3].x * 3.0) + floor(instanceMatrix[3].z * 5.0);
        #endif`);
    shader.fragmentShader = shader.fragmentShader
      .replace("#include <common>", `#include <common>
        uniform float night; uniform float neon; uniform float brightness; uniform float snow; uniform float wet; varying float vGlow; varying vec3 vSpot; varying vec3 vFace; varying float vSeed;
        float chance(vec2 at) { return fract(sin(dot(mod(at, 289.0), vec2(12.9898, 78.233))) * 43758.5453); }`)
      .replace("#include <color_fragment>", `#include <color_fragment>
        vec3 shining = vec3(0.0);
        if (vGlow < 0.1 || (vGlow > 0.4 && vGlow < 0.6)) {
          diffuseColor.rgb *= 1.0 - 0.2 * wet;
          diffuseColor.rgb = mix(diffuseColor.rgb, ${WHITE}, snow * 0.94 * smoothstep(0.12, 0.5, normalize(vFace).y));
        }
        // The same number for the whole building, but not exactly so between its corners.
        float seed = floor(vSeed + 0.5);
        if (vGlow > 0.1 && vGlow < 0.25) shining = diffuseColor.rgb * 0.5 * brightness;
        if (vGlow > 0.25) {
          bool isWall = vGlow < 0.6; bool isLamp = vGlow > 0.6 && vGlow < 0.9;
          vec2 at = vec2(abs(vFace.x) > abs(vFace.z) ? vSpot.z : vSpot.x, vSpot.y) / (isWall ? vec2(2.3, 3.3) : vec2(3.1));
          vec2 cell = floor(at);
          float pane = 1.0;
          if (isWall) {
            // Too far away for single windows, their average is drawn, or they would flicker.
            vec2 blur = max(fwidth(at), vec2(0.001));
            vec2 part = abs(fract(at) - 0.5);
            vec2 inside = 1.0 - smoothstep(vec2(0.33, 0.28) - blur, vec2(0.33, 0.28) + blur, part);
            pane = mix(inside.x * inside.y, 0.37, smoothstep(0.3, 0.8, max(blur.x, blur.y)));
            diffuseColor.rgb = mix(diffuseColor.rgb, vec3(0.05, 0.075, 0.11), pane * 0.85);
          }
          float luck = chance(cell + seed);
          float isLit = isLamp ? 1.0 : smoothstep(0.6, 0.62, luck);
          vec3 warm = mix(vec3(0.72, 0.42, 0.17), vec3(0.8, 0.62, 0.38), fract(luck * 7.0));
          // The whole building has one color, and a few of its windows another.
          float hue = fract(chance(vec2(seed)) + step(0.9, fract(luck * 13.0)) * 0.4);
          vec3 bright = 0.5 + 0.5 * cos(6.2832 * (hue * 0.55 + 0.5 + vec3(0.0, 0.33, 0.62)));
          shining = mix(warm, isLamp ? diffuseColor.rgb * 1.6 : bright * 1.25, neon) * pane * isLit * night;
        }`)
      .replace("#include <emissivemap_fragment>", "#include <emissivemap_fragment>\n totalEmissiveRadiance += shining;");
  };
  return material;
}

/** Grass and grain that the wind moves: more at the top, and in waves over the land. */
export function swayingMaterial(around: Surroundings) {
  const material = new THREE.MeshLambertMaterial({ vertexColors: true, side: THREE.DoubleSide });
  material.onBeforeCompile = (shader) => {
    Object.assign(shader.uniforms, { seconds: around.seconds, snow: around.snow, wet: around.wet });
    shader.vertexShader = shader.vertexShader
      .replace("#include <common>", "#include <common>\nuniform float seconds; varying float vTall;")
      .replace("#include <begin_vertex>", `#include <begin_vertex>
        vTall = position.y;
        #ifdef USE_INSTANCING
          float gust = seconds * 1.9 - instanceMatrix[3].x * 0.11 - instanceMatrix[3].z * 0.07;
          float bend = 0.10 + 0.13 * sin(gust) + 0.05 * sin(gust * 2.7 + instanceMatrix[3].x);
          transformed.x += bend * position.y * position.y / (0.6 + position.y);
          transformed.z += 0.3 * bend * position.y;
        #endif`);
    shader.fragmentShader = shader.fragmentShader
      .replace("#include <common>", "#include <common>\nuniform float snow; uniform float wet; varying float vTall;")
      .replace("#include <color_fragment>", `#include <color_fragment>
        diffuseColor.rgb *= 1.0 - 0.2 * wet;
        // Its feet are in the snow, and some of it lies on the blades.
        diffuseColor.rgb = mix(diffuseColor.rgb, ${WHITE}, snow * (0.35 + 0.6 * (1.0 - smoothstep(0.0, 0.25, vTall))));`);
  };
  return material;
}

/** Rain and snow on what has one plain material: the land, rails, the edges of a deck, and the road itself. */
export function weathered<M extends THREE.MeshLambertMaterial>(material: M, around: Surroundings, isRoad = false): M {
  material.onBeforeCompile = (shader) => {
    const { seconds, snow, wet, sheen, streaks, neon } = around;
    Object.assign(shader.uniforms, { seconds, snow, wet, sheen, streaks, neon });
    shader.vertexShader = shader.vertexShader
      .replace("#include <common>", "#include <common>\nvarying float vUp;")
      .replace("#include <begin_vertex>", "#include <begin_vertex>\n vUp = normal.y;");
    shader.fragmentShader = shader.fragmentShader
      .replace("#include <common>", `#include <common>
        uniform float seconds; uniform float snow; uniform float wet; uniform vec3 sheen; uniform float streaks; uniform float neon; varying float vUp;
        ${isRoad ? NOISE : ""}`)
      .replace("#include <color_fragment>", `#include <color_fragment>${isRoad ? ROAD_COLOR : LAND_COLOR}`);
    if (isRoad) shader.fragmentShader = shader.fragmentShader.replace("#include <opaque_fragment>", `${ROAD_SHINE}\n#include <opaque_fragment>`);
  };
  // Else both kinds would share one program.
  material.customProgramCacheKey = () => (isRoad ? "road" : "land");
  return material;
}

/** Repeats after 32 cells along the road, which is 100 m, so it has no seams. */
const NOISE = `
  float dice(vec2 at) { return fract(sin(dot(vec2(at.x, mod(at.y, 32.0)), vec2(12.9898, 78.233))) * 43758.5453); }
  float cloudy(vec2 at) {
    vec2 cell = floor(at); vec2 part = fract(at); part *= part * (3.0 - 2.0 * part);
    return mix(mix(dice(cell), dice(cell + vec2(1.0, 0.0)), part.x), mix(dice(cell + vec2(0.0, 1.0)), dice(cell + vec2(1.0, 1.0)), part.x), part.y);
  }`;
const LAND_COLOR = `
  diffuseColor.rgb *= 1.0 - 0.25 * wet;
  diffuseColor.rgb = mix(diffuseColor.rgb, ${WHITE}, snow * 0.96 * smoothstep(0.55, 0.85, vUp));`;
/** `across` is in meters from the middle. The plow left snow at the edges, and wheels keep two tracks clear. */
const ROAD_COLOR = `
  float across = (vMapUv.x - 0.5) * 8.0;
  float uneven = cloudy(vec2(across * 0.9 + 9.0, vMapUv.y * 4.0));
  float pool = smoothstep(0.38, 0.82, uneven);
  diffuseColor.rgb *= 1.0 - wet * (0.42 + 0.2 * pool);
  float tracks = exp(-pow((abs(across) - 0.85) / 0.36, 2.0));
  float lying = max(smoothstep(2.5, 3.5, abs(across) + 1.3 * (uneven - 0.5)), 0.42 * uneven * (1.0 - tracks));
  diffuseColor.rgb = mix(diffuseColor.rgb, ${WHITE}, snow * 0.95 * lying);`;
/** No real mirror: the sky at a flat angle, and long soft lights where lamps would be seen in the water. */
const ROAD_SHINE = `
  if (wet > 0.0) {
    float flat_ = pow(1.0 - clamp(dot(normalize(vViewPosition), normal), 0.0, 1.0), 4.0);
    outgoingLight = mix(outgoingLight, sheen, wet * clamp(flat_ * (0.35 + 0.5 * pool) + 0.10 * pool, 0.0, 0.8));
    float wave = cloudy(vec2(across * 1.2 + seconds * 1.1, vMapUv.y * 8.0 - seconds * 1.6)) - 0.5;
    float cell = floor(vMapUv.y * 0.64);
    for (int i = 0; i < 2; i++) {
      float own = dice(vec2(cell * 3.0 + float(i) * 7.0, 5.0));
      float middle = (i == 0 ? -1.0 : 1.0) * (1.3 + 2.1 * own);
      float along = fract(vMapUv.y * 0.64);
      float soft = exp(-pow((across - middle + wave * 0.3) / 0.34, 2.0)) * sin(3.1416 * along) * (0.75 + 0.5 * wave);
      vec3 lamp = mix(vec3(1.0, 0.76, 0.48), 0.5 + 0.5 * cos(6.2832 * (own * 0.55 + 0.5 + vec3(0.0, 0.33, 0.62))), neon);
      outgoingLight += lamp * soft * streaks * wet * 0.5;
    }
  }`;
