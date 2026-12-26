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
}

export const newSurroundings = (): Surroundings => ({ seconds: { value: 0 }, night: { value: 0 }, neon: { value: 0 }, brightness: { value: 1 } });

/**
 * One material for all that stands beside the road. Its colors are in the corners. The corners also say what shines:
 * 1 a pane of glass that is lit in some places, 0.75 a lamp, 0.5 a plain wall on which rows of windows are drawn here, 0.2 a cloud,
 * so a tall building costs a few triangles.
 */
export function standingMaterial(around: Surroundings) {
  const material = new THREE.MeshLambertMaterial({ vertexColors: true, side: THREE.DoubleSide });
  material.onBeforeCompile = (shader) => {
    Object.assign(shader.uniforms, { night: around.night, neon: around.neon, brightness: around.brightness });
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
        uniform float night; uniform float neon; uniform float brightness; varying float vGlow; varying vec3 vSpot; varying vec3 vFace; varying float vSeed;
        float chance(vec2 at) { return fract(sin(dot(mod(at, 289.0), vec2(12.9898, 78.233))) * 43758.5453); }`)
      .replace("#include <color_fragment>", `#include <color_fragment>
        vec3 shining = vec3(0.0);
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
    shader.uniforms.seconds = around.seconds;
    shader.vertexShader = shader.vertexShader
      .replace("#include <common>", "#include <common>\nuniform float seconds;")
      .replace("#include <begin_vertex>", `#include <begin_vertex>
        #ifdef USE_INSTANCING
          float gust = seconds * 1.9 - instanceMatrix[3].x * 0.11 - instanceMatrix[3].z * 0.07;
          float bend = 0.10 + 0.13 * sin(gust) + 0.05 * sin(gust * 2.7 + instanceMatrix[3].x);
          transformed.x += bend * position.y * position.y / (0.6 + position.y);
          transformed.z += 0.3 * bend * position.y;
        #endif`);
  };
  return material;
}
