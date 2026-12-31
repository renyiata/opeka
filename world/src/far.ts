import * as THREE from "three";
import { type Air, GLOW, inAir } from "./air.ts";
import type { ThemeName } from "./messages.ts";
import { mulberry } from "./random.ts";
import type { Sky } from "./sky.ts";
import { noise } from "./textures.ts";

const AROUND = 170;
const RINGS = 11;
const [NEAR_M, FAR_M] = [470, 890];
/** Two wave textures of different sizes that move across each other. */
const WAVES = [0.013, 0.047];

/**
 * The colors of the ring from low to high, and the surface below it: the sea, or a plain of one color with its own
 * height.
 */
const RINGS_OF: Record<ThemeName, { colors: readonly [number, number, number]; floor: { color: number; at: number } | null }> = {
  mountain: { colors: [0x3f6444, 0x7b7a80, 0xf4f7fb], floor: { color: 0x4c7040, at: 0 } },
  coast: { colors: [0x7f8f52, 0xa88462, 0xa88462], floor: null },
  forest: { colors: [0x45704a, 0x55805a, 0x6a8a60], floor: { color: 0x4c7040, at: 0 } },
  kart: { colors: [0xffffff, 0xffffff, 0xffffff], floor: { color: 0xf2f6ff, at: -19 } },
  platformer: { colors: [0x63bf6c, 0x7fd07a, 0xa6e08c], floor: null },
  neon: { colors: [0x1d1d38, 0x24244a, 0x2c2a58], floor: { color: 0x0c0d1c, at: -7.2 } },
  city: { colors: [0xa9adb8, 0xb9b2aa, 0x9aa2b2], floor: { color: 0x8d8f86, at: 1.9 } },
  plains: { colors: [0x9aab5c, 0xb0a860, 0xb0a860], floor: { color: 0xa3ab58, at: 1.2 } },
};
const NEON = [0xff3fa8, 0x37e6ff, 0xffc53d, 0x8f7bff].map((hex) => new THREE.Color(hex));
const WARM = new THREE.Color(0xffc27a);

/** The distant scenery: the mountains around, the valley floor and the sea. It moves with the vehicle. */
export class Far {
  readonly group = new THREE.Group();
  /** The material of the current world. Its light is baked once for each sky, so it costs almost nothing. */
  private hills: Ring | null = null;
  private theme: ThemeName | null = null;
  private readonly peaks: THREE.Mesh<THREE.BufferGeometry, THREE.MeshBasicMaterial>;
  private readonly valley: THREE.Mesh<THREE.BufferGeometry, THREE.MeshLambertMaterial>;
  private readonly sea: THREE.Mesh<THREE.BufferGeometry, THREE.ShaderMaterial>;
  private seconds = 0;

  constructor(waves: THREE.Texture, air: Air) {
    this.peaks = new THREE.Mesh(new THREE.BufferGeometry(), inAir(new THREE.MeshBasicMaterial({ vertexColors: true, fog: false }), air));
    const disc = new THREE.CircleGeometry(895, 64).rotateX(-Math.PI / 2);
    this.valley = new THREE.Mesh(disc, inAir(new THREE.MeshLambertMaterial({ color: 0x4c7040 }), air));
    this.sea = new THREE.Mesh(
      disc,
      new THREE.ShaderMaterial({
        uniforms: {
          waves: { value: waves }, offsets: { value: new THREE.Vector4() }, drift: { value: 0 },
          deep: { value: new THREE.Color() }, horizon: { value: new THREE.Color() }, top: { value: new THREE.Color() },
          sun: { value: new THREE.Color() }, toSun: { value: new THREE.Vector3() }, haze: { value: new THREE.Vector2(330, 880) },
          hazeSun: air.hazeSun, gradeTint: air.gradeTint, gradeMore: air.gradeMore,
        },
        vertexShader: "varying vec3 at; void main() { vec4 w = modelMatrix * vec4(position, 1.0); at = w.xyz; gl_Position = projectionMatrix * viewMatrix * w; }",
        fragmentShader: `
          uniform sampler2D waves; uniform vec4 offsets; uniform float drift;
          uniform vec3 deep; uniform vec3 horizon; uniform vec3 top; uniform vec3 sun; uniform vec3 toSun; uniform vec2 haze; uniform vec3 hazeSun; varying vec3 at;
          ${GLOW}
          void main() {
            vec3 toEye = cameraPosition - at;
            float away = length(toEye);
            toEye /= away;
            vec4 a = texture2D(waves, at.xz * ${WAVES[0]} + offsets.xy + drift * vec2(0.9, 0.5));
            vec4 b = texture2D(waves, at.zx * ${WAVES[1]} + offsets.zw + drift * vec2(-1.7, 1.1));
            float rough = 0.55 * exp(-away / 420.0) + 0.05;
            vec2 tilt = (a.xy + b.xy - 1.0) * rough;
            vec3 up = normalize(vec3(tilt.x, 1.0, tilt.y));
            float mirror = 0.03 + 0.97 * pow(1.0 - max(dot(up, toEye), 0.0), 5.0);
            vec3 back = reflect(-toEye, up);
            vec3 sky = mix(horizon, top, pow(clamp(back.y, 0.0, 1.0), 0.55));
            vec3 color = mix(deep * (0.8 + 0.5 * b.z), sky, clamp(mirror, 0.0, 0.85));
            float glint = pow(max(dot(back, toSun), 0.0), 160.0);
            color += sun * (glint * 1.6 + 0.12 * pow(max(dot(back, toSun), 0.0), 12.0));
            color += vec3(0.35) * smoothstep(0.66, 0.78, a.w * 0.5 + b.z * 0.5) * exp(-away / 160.0);
            color = mix(color, horizon + hazeSun * glowOf(max(dot(-toEye, toSun), 0.0)), smoothstep(haze.x, haze.y, away) * (haze.x < 300.0 ? 1.0 : 0.85));
            gl_FragColor = vec4(color, 1.0);
            #include <tonemapping_fragment>
            #include <colorspace_fragment>
          }`,
      }),
    );
    this.sea.renderOrder = -1;
    this.group.add(this.peaks, this.valley, this.sea);
    for (const mesh of [this.valley, this.sea, this.peaks]) mesh.frustumCulled = false;
  }

  set(theme: ThemeName, sky: Sky, isHazed = true) {
    const { colors, floor } = RINGS_OF[theme];
    if (theme !== this.theme) {
      this.theme = theme;
      this.peaks.geometry.dispose();
      this.hills = theme === "city" || theme === "neon" ? skyline() : ring(theme);
      this.peaks.geometry = this.hills.shape;
    }
    this.valley.visible = floor !== null;
    this.sea.visible = floor === null;
    if (floor) {
      this.valley.material.color.setHex(floor.color);
      if (sky.isWhite) this.valley.material.color.lerp(SNOW, 0.95);
      this.valley.position.y = floor.at;
    }
    light(this.hills!, theme, colors, sky, isHazed);
    const { deep, horizon, top, sun, toSun } = this.sea.material.uniforms;
    horizon!.value.copy(sky.horizon);
    top!.value.copy(sky.top);
    sun!.value.copy(sky.sunColor).multiplyScalar((sky.sunStrength / 2.2) * sky.glare);
    toSun!.value.copy(sky.toSun);
    this.sea.material.uniforms.haze!.value.set(...(sky.isHazy ? [40, 260] : [330, 880]));
    deep!.value.setHex(theme === "platformer" ? 0x1a86a8 : 0x0f5a78).multiplyScalar(sky.brightness).lerp(sky.horizon, 0.12);
  }

  /** `x` and `z` are the position of the vehicle, so that the waves stay in place and don't move along. */
  update(seconds: number, x: number, z: number) {
    this.seconds += seconds;
    if (!this.sea.visible) return;
    const [slow, quick] = WAVES as [number, number];
    this.sea.material.uniforms.offsets!.value.set((x * slow) % 1, (z * slow) % 1, (z * quick) % 1, (x * quick) % 1);
    this.sea.material.uniforms.drift!.value = (this.seconds * 0.008) % 100;
  }
}

interface Ring {
  shape: THREE.BufferGeometry;
  /** For each triangle: its normal, its height, and a random number. */
  normals: Float32Array;
  heights: Float32Array;
  /** Only set in a skyline: 1 to 5 for a window that is lit at night, and its color. */
  windows?: Uint8Array;
}

/** Interpolates between the four values around a place. */
function smooth(field: Float32Array, size: number, x: number, y: number) {
  const [x0, y0] = [Math.floor(x), Math.floor(y)];
  const at = (i: number, j: number) => field[((y0 + j) & (size - 1)) * size + ((x0 + i) & (size - 1))]!;
  const [fx, fy] = [x - x0, y - y0];
  return (at(0, 0) * (1 - fx) + at(1, 0) * fx) * (1 - fy) + (at(0, 1) * (1 - fx) + at(1, 1) * fx) * fy;
}

const SHAPES: Record<Exclude<ThemeName, "city" | "neon">, { seed: number; cells: number }> = {
  mountain: { seed: 51, cells: 9 }, coast: { seed: 52, cells: 6 }, forest: { seed: 54, cells: 7 }, kart: { seed: 55, cells: 12 },
  platformer: { seed: 56, cells: 6 }, plains: { seed: 57, cells: 4 },
};

/**
 * Jagged mountains all around, hills on the land side and islands in the sea, or the distant scenery of another world.
 */
function ring(theme: Exclude<ThemeName, "city" | "neon">): Ring {
  const size = 128;
  const field = noise(size, SHAPES[theme].seed, SHAPES[theme].cells, 4);
  const random = mulberry(53);
  const wobble = Float32Array.from({ length: AROUND * RINGS }, () => random() - 0.5);
  const corner = (ringIndex: number, around: number) => {
    const i = ((around % AROUND) + AROUND) % AROUND;
    const angle = ((i + 0.35 * wobble[ringIndex * AROUND + i]!) / AROUND) * 2 * Math.PI;
    const part = ringIndex / (RINGS - 1);
    const radius = NEAR_M + (FAR_M - NEAR_M) * part;
    const [x, z] = [Math.sin(angle) * radius, -Math.cos(angle) * radius];
    const value = smooth(field, size, (x / 1900 + 0.5) * size, (z / 1900 + 0.5) * size);
    const ridge = 1 - Math.abs(2 * value - 1);
    // Low at both ends, so the front meets the ground and the back is never visible from the side.
    const rises = Math.min(1, part * 2.4) * (part > 0.99 ? 0 : 1);
    let y: number;
    if (theme === "forest") y = rises * (12 + 95 * ridge ** 1.7 * (0.35 + 0.65 * part)) - 6;
    else if (theme === "plains") y = rises * (3 + 20 * ridge ** 2) - 3;
    // Banks of clouds.
    else if (theme === "kart") y = rises * (10 + 80 * ridge ** 1.4 * (0.4 + 0.6 * part)) - 24;
    // Round hills in the sea.
    else if (theme === "platformer") y = rises * (95 * Math.max(0, Math.sin(angle * 13 + 2 * Math.sin(angle * 3))) ** 0.6 * Math.sin(Math.PI * Math.min(1, part * 1.15)) * (0.45 + 0.75 * value)) - 4;
    else if (theme === "mountain") {
      y = rises * (14 + 225 * ridge ** 2.6 * (0.3 + 0.7 * part)) - 6;
    } else {
      const land = Math.min(1, Math.max(0, -Math.sin(angle) * 1.5 + 0.12));
      const island = Math.max(0, ridge - 0.86) * 260 * (part > 0.4 && part < 0.9 ? 1 : 0);
      y = rises * Math.max(land * (18 + 120 * ridge ** 2.4), Math.sin(angle) > 0 ? island : 0) - 3;
    }
    return [x, y, z] as const;
  };
  const corners: number[] = [];
  for (let r = 0; r < RINGS - 1; r++) {
    for (let i = 0; i < AROUND; i++) {
      const [a, b, c, d] = [corner(r, i), corner(r, i + 1), corner(r + 1, i), corner(r + 1, i + 1)];
      corners.push(...a, ...b, ...c, ...b, ...d, ...c);
    }
  }
  return ringOf(corners);
}

function ringOf(corners: number[], windows?: number[]): Ring {
  const shape = new THREE.BufferGeometry().setAttribute("position", new THREE.Float32BufferAttribute(corners, 3));
  shape.computeVertexNormals();
  const normals = Float32Array.from(shape.getAttribute("normal").array);
  shape.deleteAttribute("normal");
  shape.setAttribute("color", new THREE.Float32BufferAttribute(new Float32Array(corners.length), 3));
  return { shape, normals, heights: Float32Array.from({ length: corners.length / 3 }, (_, i) => corners[i * 3 + 1]!), ...(windows && { windows: Uint8Array.from(windows) }) };
}

/** Tall buildings all around, with rows of windows on the inner side. */
function skyline(): Ring {
  const random = mulberry(58);
  const corners: number[] = [];
  const windows: number[] = [];
  const add = (points: number[][], lit: number) => {
    for (const i of [0, 1, 2, 0, 2, 3]) {
      corners.push(...points[i]!);
      windows.push(lit);
    }
  };
  for (let i = 0; i < 150; i++) {
    const angle = ((i + 0.5 * random()) / 150) * 2 * Math.PI;
    const isBack = i % 2 === 0;
    const radius = (isBack ? 720 : 520) + 90 * random();
    const wide = 13 + 13 * random();
    // Some quarters are taller than others.
    const tall = (22 + 95 * random() ** 1.8) * (0.7 + 0.5 * Math.sin(angle * 3 + 1)) * (isBack ? 1.5 : 1) + 12;
    const [ax, az] = [Math.cos(angle), Math.sin(angle)];
    const at = (side: number, y: number, near: number) => [Math.sin(angle) * (radius - near) + ax * side, y, -Math.cos(angle) * (radius - near) + az * side];
    add([at(-wide, -20, wide), at(wide, -20, wide), at(wide, tall, wide), at(-wide, tall, wide)], 0);
    add([at(-wide, tall, wide), at(wide, tall, wide), at(wide, tall, -wide), at(-wide, tall, -wide)], 0);
    add([at(wide, -20, wide), at(wide, -20, -wide), at(wide, tall, -wide), at(wide, tall, wide)], 0);
    add([at(-wide, -20, -wide), at(-wide, -20, wide), at(-wide, tall, wide), at(-wide, tall, -wide)], 0);
    const [columns, hue] = [Math.floor(wide / 3.2), Math.floor(random() * 4)];
    for (let y = 8; y < tall - 4; y += 6.5) {
      for (let column = 0; column < columns; column++) {
        if (random() < 0.62) continue;
        const x = -wide + ((column + 0.5) / columns) * 2 * wide;
        add([at(x - 1.5, y, wide + 0.6), at(x + 1.5, y, wide + 0.6), at(x + 1.5, y + 2.6, wide + 0.6), at(x - 1.5, y + 2.6, wide + 0.6)], 1 + (random() < 0.8 ? hue : 4));
      }
    }
  }
  return ringOf(corners, windows);
}

const color = new THREE.Color();
const normal = new THREE.Vector3();

function light(ring: Ring, theme: ThemeName, hexes: readonly number[], sky: Sky, isHazed: boolean) {
  const at = ring.shape.getAttribute("position");
  const colors = ring.shape.getAttribute("color") as THREE.BufferAttribute;
  const [low, middle, high] = hexes.map((hex) => new THREE.Color(hex)) as [THREE.Color, THREE.Color, THREE.Color];
  const isCity = ring.windows !== undefined;
  for (let i = 0; i < at.count; i++) {
    normal.fromArray(ring.normals, i * 3);
    // The same for the three vertices of a face, so its edges stay sharp.
    const first = i - (i % 3);
    const up = (ring.heights[first]! + ring.heights[first + 1]! + ring.heights[first + 2]!) / 3;
    if (theme === "mountain" || theme === "coast") color.copy(up > 128 - normal.y * 45 ? high : up > 70 || normal.y < 0.6 ? middle : low);
    else if (isCity) color.copy([low, middle, high][Math.floor(first / 6 / 7) % 3]!);
    else color.copy(low).lerp(up > 45 ? high : middle, Math.min(1, Math.max(0, up / 45)));
    if (sky.isWhite) color.lerp(SNOW, 0.92 * Math.min(1, Math.max(0, (normal.y - 0.35) / 0.35)));
    const lit = Math.max(0, normal.dot(sky.toLight)) * sky.sunStrength * 0.42 + sky.fillStrength * 0.42 * (0.6 + 0.4 * normal.y);
    color.multiplyScalar(lit).multiply(tint.copy(sky.sunColor).lerp(sky.top, 0.35).lerp(WHITE, 0.45));
    const away = Math.hypot(at.getX(i), at.getZ(i));
    // Haze is stronger far away and close to the ground.
    const haze = Math.min(1, 0.26 + 0.3 * ((away - NEAR_M) / (FAR_M - NEAR_M)) + 0.4 * Math.max(0, 1 - ring.heights[i]! / 55)) * (1 - sky.haze) + sky.haze;
    // The color of the sky behind it.
    air.copy(sky.horizon);
    if (isHazed) {
      const near = Math.max(0, normal.set(at.getX(i), ring.heights[i]!, at.getZ(i)).normalize().dot(sky.toSun));
      air.add(tint.copy(sky.hazeSun).multiplyScalar(near ** 9));
    }
    const lamp = sky.isDark ? ring.windows?.[i] ?? 0 : 0;
    if (lamp > 0) color.copy(theme === "neon" && lamp < 5 ? NEON[lamp - 1]! : WARM).lerp(air, sky.haze * 0.96);
    else color.lerp(air, haze);
    colors.setXYZ(i, color.r, color.g, color.b);
  }
  colors.needsUpdate = true;
}

const tint = new THREE.Color();
const air = new THREE.Color();
const WHITE = new THREE.Color(0xffffff);
const SNOW = new THREE.Color().setRGB(0.78, 0.83, 0.9);
