import * as THREE from "three";
import type { ThemeName } from "./messages.ts";

/**
 * The shapes of particles. Streaks and flames are aligned with their direction, and all others face the camera. A flame
 * begins at its origin and never reaches in front of it.
 */
const [PUFF, STREAK, STAR, LEAF, RING, FLAME] = [0, 1, 2, 3, 4, 5];

/** A group of particles from one or two places on a vehicle. In meters and seconds; +z is behind it. */
interface Jet {
  what: number;
  count: number;
  /** The origin. Mirrored on the other side if `x` is not 0. */
  from: readonly [number, number, number];
  /** How far around the origin they start. */
  around?: number;
  way: readonly [number, number, number];
  /** How much the direction of each particle varies. */
  loose?: number;
  falls?: number;
  life: number;
  size: readonly [number, number];
  /** The length, as a multiple of the width. */
  long?: number;
  colors: readonly [number, number];
  /** 1 adds light, and 0 covers the background. */
  light: number;
  /** How much they tumble and sway in the wind. */
  sways?: number;
  /** The opacity, if it is less than 1. */
  faint?: number;
}

/** Each vehicle has its own small effect for being on target (VIEW-10), and a color for the faint light under it. */
export const CUES: Record<ThemeName, { glow: number; jets: readonly Jet[] }> = {
  // Small steady flames from the two exhaust pipes of a rally car.
  mountain: { glow: 0xff9a3c, jets: [
    { what: FLAME, count: 16, from: [0.5, 0.38, 2.03], around: 0.01, way: [0, 0, 1.6], loose: 0.1, life: 0.17, size: [0.13, 0.07], long: 3.4, colors: [0xffb23c, 0xf0480c], light: 0.35 },
  ] },
  // The four exhaust pipes of a sports car: steady blue jets with a violet end.
  coast: { glow: 0x5a8cff, jets: [0.36, 0.5].map((x) => (
    { what: FLAME, count: 16, from: [x, 0.38, 2.15], around: 0.01, way: [0, 0, 1.6], loose: 0.1, life: 0.17, size: [0.12, 0.06], long: 4.5, colors: [0x3a94f8, 0x7a34e8], light: 0.3 } as const)) },
  // The buggy whirls up leaves.
  forest: { glow: 0xe8b040, jets: [
    { what: LEAF, count: 26, from: [0.98, 0.15, 1.6], around: 0.35, way: [0.3, 2.3, 4], loose: 1.6, falls: 2.6, life: 1.3, size: [0.2, 0.16], colors: [0xe8a01e, 0xc8501a], light: 0, sways: 0.35 },
    { what: LEAF, count: 14, from: [0.98, 0.15, 1.6], around: 0.35, way: [0.3, 1.9, 4.4], loose: 1.6, falls: 2.4, life: 1.2, size: [0.18, 0.14], colors: [0xa8c832, 0x6a9a24], light: 0, sways: 0.35 },
  ] },
  // Stars fall out of the toy beside its key.
  platformer: { glow: 0xffd23c, jets: [
    { what: STAR, count: 9, from: [0.34, 1.05, 1.75], around: 0.1, way: [0.7, 2.5, 2.2], loose: 1, falls: 5.5, life: 1.1, size: [0.12, 0.3], colors: [0xffd23c, 0xffb020], light: 0.1 },
    { what: STAR, count: 7, from: [0.34, 1.05, 1.75], around: 0.1, way: [0.8, 2.2, 2.4], loose: 1, falls: 5.5, life: 1.1, size: [0.1, 0.24], colors: [0xff7ab8, 0xf0509a], light: 0.1 },
  ] },
  // Flames from the two pipes at the top of the kart, in the direction of the pipes: up and back.
  kart: { glow: 0xff9a2c, jets: [
    { what: FLAME, count: 22, from: [0.455, 1.18, 1.34], around: 0.02, way: [0, 0.8, 0.8], loose: 0.15, life: 0.22, size: [0.34, 0.24], long: 1.6, colors: [0xffb23c, 0xf0480c], light: 0.35 },
  ] },
  // Rings of plasma behind the futuristic car.
  neon: { glow: 0x30d8ff, jets: [
    { what: RING, count: 5, from: [0, 0.62, 2.45], way: [0, 0, 5], life: 0.95, size: [0.45, 1.5], colors: [0x28d8ff, 0xf02cc0], light: 0.9 },
  ] },
  // The tram's wheels strike sparks from its two rails.
  city: { glow: 0xffb860, jets: [
    { what: STREAK, count: 34, from: [0.98, 0.06, 2.9], around: 0.05, way: [0, 0.9, 6.5], loose: 0.9, falls: 5, life: 0.62, size: [0.08, 0.04], long: 5, colors: [0xffd070, 0xff7a1c], light: 0.8 },
  ] },
  // The pickup's rear wheels raise dust.
  plains: { glow: 0xd8b888, jets: [
    { what: PUFF, count: 26, from: [0.75, 0.22, 1.6], around: 0.25, way: [0.35, 0.55, 3.4], loose: 0.8, life: 1.35, size: [0.45, 1.7], colors: [0xc9a97c, 0xbfa684], light: 0, faint: 0.3 },
  ] },
};

export const hasFlames = (theme: ThemeName) => CUES[theme].jets.some(({ what }) => what === FLAME);

const MOST = Math.max(...Object.values(CUES).map(({ jets }) => jets.reduce((sum, { count, from }) => sum + count * (from[0] === 0 ? 1 : 2), 0)));

const VERTEX = `
  uniform float seconds; uniform float strength;
  attribute vec4 start; attribute vec4 way; attribute vec4 how; attribute vec4 more; attribute vec4 own;
  attribute vec3 tint; attribute vec3 tintLate;
  varying vec2 at; varying vec3 vTint; varying float vShown; varying float vLight; varying float vWhat; varying float vTurn;
  float dice(float a, float b) { return fract(sin(a * 12.9898 + b * 78.233) * 43758.5453); }
  void main() {
    // start: place, what. way: way, how much it falls. how: life, first and last size, length. more: around, loose, sways, how much it covers. own: light and chances.
    float turns = seconds / how.x + own.y;
    float age = fract(turns);
    float life = mod(floor(turns), 512.0);
    vec3 chance = vec3(dice(own.z, life), dice(own.w, life + 3.0), dice(own.z + own.w, life + 7.0)) - 0.5;
    float t = age * how.x;
    vec3 speed = way.xyz + more.y * chance.yzx;
    vec3 place = start.xyz + more.x * chance + speed * t;
    place.y = max(place.y - way.w * 0.5 * t * t, 0.05);
    place.x += more.z * sin(t * 6.0 + own.z * 40.0) * age;
    // Fewer first, then paler.
    float shown = more.w * smoothstep(own.w * 0.6, own.w * 0.6 + 0.4, strength);
    float size = mix(how.y, how.z, age) * (0.7 + 0.6 * dice(own.w, life));
    at = position.xy * 2.0;
    vWhat = start.w; vLight = own.x;
    vTint = mix(tint, tintLate, age);
    vShown = shown * smoothstep(0.0, 0.08, age) * (1.0 - smoothstep(0.55, 1.0, age));
    // How a leaf is turned, or how long a flame is.
    vTurn = start.w == ${FLAME}.0 ? how.w : cos(t * 9.0 + own.z * 30.0);
    vec4 view = modelViewMatrix * vec4(place, 1.0);
    vec2 along = vec2(0.0, 1.0);
    float stretch = how.w;
    if (start.w == ${STREAK}.0 || start.w == ${FLAME}.0) {
      vec3 seen = normalize((modelViewMatrix * vec4(speed - vec3(0.0, way.w * t, 0.0), 0.0)).xyz);
      float flat_ = length(seen.xy);
      along = seen.xy / max(flat_, 0.001);
      // A flame points the way it really flies, also toward the camera. Seen from its end it is round.
      if (start.w == ${FLAME}.0) {
        view.xyz += seen * size * how.w * (position.y + 0.5) * step(0.004, vShown);
        stretch = 1.0 - flat_;
      }
    } else if (start.w == ${STAR}.0 || start.w == ${LEAF}.0) {
      float angle = own.z * 6.28 + t * (chance.x + 0.6) * 6.0;
      along = vec2(sin(angle), cos(angle));
    }
    view.xy += size * (vec2(along.y, -along.x) * position.x + along * position.y * stretch) * step(0.004, vShown);
    gl_Position = projectionMatrix * view;
  }`;
const FRAGMENT = `
  varying vec2 at; varying vec3 vTint; varying float vShown; varying float vLight; varying float vWhat; varying float vTurn;
  void main() {
    float far = length(at);
    float full; vec3 color = vTint;
    if (vWhat > 4.5) {
      if (vTurn < 2.0) {
        // A short one is round like an egg.
        float along = (at.y + 0.2) / (at.y < -0.2 ? 0.8 : 1.2);
        full = min(1.0, max(1.0 - length(vec2(at.x, along)), 0.0) * 2.4);
      } else {
        // A long one is widest where it leaves the pipe, and pointed at its end.
        float along = at.y * 0.5 + 0.5;
        full = max(1.0 - abs(at.x) / (0.9 * sqrt(1.0 - along) + 0.02), 0.0);
        full = min(1.0, full * 2.0) * (1.0 - along * along);
      }
    } else if (vWhat < 1.5) {
      full = max(1.0 - far, 0.0);
      full = min(1.0, full * 1.7);
    } else if (vWhat < 2.5) {
      // Five points: straight lines from each tip to the dents beside it.
      float part = abs(mod(atan(at.x, at.y) + 0.6283, 1.2566) - 0.6283);
      float edge = 0.95 * 0.45 * 0.5878 / (0.95 * sin(part) + 0.45 * sin(0.6283 - part));
      full = 1.0 - smoothstep(edge - 0.08, edge, far);
      color *= 1.0 - 0.28 * smoothstep(edge - 0.3, edge - 0.12, far);
    } else if (vWhat < 3.5) {
      // Seen from the side it is narrow, and its other face is darker.
      vec2 flat_ = vec2(at.x / (0.25 + 0.75 * abs(vTurn)), at.y);
      full = 1.0 - smoothstep(0.8, 0.95, abs(flat_.x) * 1.7 + flat_.y * flat_.y);
      color *= vTurn > 0.0 ? 1.0 : 0.74;
    } else {
      full = smoothstep(0.17, 0.0, abs(far - 0.8)) + 0.12 * (1.0 - smoothstep(0.7, 0.8, far));
    }
    full *= vShown;
    if (full < 0.01) discard;
    gl_FragColor = vec4(color * full, full * (1.0 - vLight));
  }`;

/** All particles of a vehicle, in one draw call and moved by the GPU. */
export class Cue {
  readonly mesh: THREE.Mesh;
  private readonly shape = new THREE.InstancedBufferGeometry();
  private readonly uniforms = { seconds: { value: 0 }, strength: { value: 0 } };

  constructor() {
    const quad = new THREE.PlaneGeometry(1, 1);
    this.shape.setIndex(quad.getIndex()).setAttribute("position", quad.getAttribute("position"));
    for (const [name, size] of [["start", 4], ["way", 4], ["how", 4], ["more", 4], ["own", 4], ["tint", 3], ["tintLate", 3]] as const) {
      this.shape.setAttribute(name, new THREE.InstancedBufferAttribute(new Float32Array(MOST * size), size));
    }
    const material = new THREE.ShaderMaterial({
      uniforms: this.uniforms, vertexShader: VERTEX, fragmentShader: FRAGMENT, transparent: true, depthWrite: false,
      blending: THREE.CustomBlending, blendSrc: THREE.OneFactor, blendDst: THREE.OneMinusSrcAlphaFactor,
    });
    this.mesh = new THREE.Mesh(this.shape, material);
    this.mesh.frustumCulled = false;
    this.mesh.renderOrder = 3;
  }

  setTheme(theme: ThemeName) {
    const put = (name: string, i: number, ...values: number[]) => (this.shape.getAttribute(name) as THREE.BufferAttribute).set(values, i * values.length);
    // The shader writes to the screen directly, so the colors are not converted.
    const parts = (hex: number) => [(hex >> 16) / 255, ((hex >> 8) & 255) / 255, (hex & 255) / 255];
    const chance = (i: number, k: number) => Math.abs(Math.sin(i * 91.7 + k * 47.3) * 9301.7) % 1;
    let i = 0;
    for (const { what, count, from, around = 0, way, loose = 0, falls = 0, life, size, long = 1, colors, light, sways = 0, faint = 1 } of CUES[theme].jets) {
      for (const side of from[0] === 0 ? [1] : [-1, 1]) {
        for (let n = 0; n < count; n++, i++) {
          put("start", i, side * from[0], from[1], from[2], what);
          put("way", i, side * way[0], way[1], way[2], falls);
          put("how", i, life, size[0], size[1], long);
          put("more", i, around, loose, sways, faint);
          put("own", i, light, (n + 0.6 * chance(i, 1)) / count, chance(i, 2), chance(i, 3));
          put("tint", i, ...parts(colors[0]));
          put("tintLate", i, ...parts(colors[1]));
        }
      }
    }
    this.shape.instanceCount = i;
    for (const one of Object.values(this.shape.attributes)) (one as THREE.BufferAttribute).needsUpdate = true;
  }

  update(seconds: number, strength: number) {
    this.uniforms.seconds.value = seconds;
    this.uniforms.strength.value = strength;
    this.mesh.visible = strength > 0;
  }
}
