import * as THREE from "three";
import type { ThemeName } from "./messages.ts";
import { mulberry } from "./random.ts";
import type { Sky } from "./sky.ts";
import { noise } from "./textures.ts";

const AROUND = 170;
const RINGS = 11;
const [NEAR_M, FAR_M] = [470, 890];
/** Two pictures of waves of different sizes that move across each other. */
const WAVES = [0.013, 0.047];

/** What is too far away to move: the mountains around, the valley floor and the sea. It goes along with the vehicle. */
export class Far {
  readonly group = new THREE.Group();
  private readonly hills = { mountain: ring("mountain"), coast: ring("coast") };
  private readonly peaks: Record<ThemeName, THREE.Mesh<THREE.BufferGeometry, THREE.MeshBasicMaterial>>;
  private readonly valley: THREE.Mesh<THREE.BufferGeometry, THREE.MeshLambertMaterial>;
  private readonly sea: THREE.Mesh<THREE.BufferGeometry, THREE.ShaderMaterial>;
  private seconds = 0;

  constructor(waves: THREE.Texture) {
    // Its light is worked out once for each sky, so it costs almost nothing.
    const peak = (theme: ThemeName) => new THREE.Mesh(this.hills[theme].shape, new THREE.MeshBasicMaterial({ vertexColors: true, fog: false }));
    this.peaks = { mountain: peak("mountain"), coast: peak("coast") };
    const disc = new THREE.CircleGeometry(895, 64).rotateX(-Math.PI / 2);
    this.valley = new THREE.Mesh(disc, new THREE.MeshLambertMaterial({ color: 0x4c7040 }));
    this.sea = new THREE.Mesh(
      disc,
      new THREE.ShaderMaterial({
        uniforms: {
          waves: { value: waves }, offsets: { value: new THREE.Vector4() }, drift: { value: 0 },
          deep: { value: new THREE.Color() }, horizon: { value: new THREE.Color() }, top: { value: new THREE.Color() },
          sun: { value: new THREE.Color() }, toSun: { value: new THREE.Vector3() },
        },
        vertexShader: "varying vec3 at; void main() { vec4 w = modelMatrix * vec4(position, 1.0); at = w.xyz; gl_Position = projectionMatrix * viewMatrix * w; }",
        fragmentShader: `
          uniform sampler2D waves; uniform vec4 offsets; uniform float drift;
          uniform vec3 deep; uniform vec3 horizon; uniform vec3 top; uniform vec3 sun; uniform vec3 toSun; varying vec3 at;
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
            color = mix(color, horizon, smoothstep(330.0, 880.0, away) * 0.85);
            gl_FragColor = vec4(color, 1.0);
            #include <tonemapping_fragment>
            #include <colorspace_fragment>
          }`,
      }),
    );
    this.sea.renderOrder = -1;
    this.group.add(this.peaks.mountain, this.peaks.coast, this.valley, this.sea);
    for (const mesh of [this.valley, this.sea, ...Object.values(this.peaks)]) mesh.frustumCulled = false;
  }

  set(theme: ThemeName, sky: Sky) {
    this.peaks.mountain.visible = this.valley.visible = theme === "mountain";
    this.peaks.coast.visible = this.sea.visible = theme === "coast";
    light(this.hills[theme], theme, sky);
    const { deep, horizon, top, sun, toSun } = this.sea.material.uniforms;
    horizon!.value.copy(sky.horizon);
    top!.value.copy(sky.top);
    sun!.value.copy(sky.sunColor).multiplyScalar(sky.sunStrength / 2.2);
    toSun!.value.copy(sky.toSun);
    deep!.value.setHex(0x0f5a78).multiplyScalar(sky.brightness).lerp(sky.horizon, 0.12);
  }

  /** `x` and `z` are where the vehicle is, so that the waves stay in the sea and don't come along. */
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
  /** For each triangle: its direction, how high it is, and a number of its own. */
  normals: Float32Array;
  heights: Float32Array;
}

/** Between the four numbers around a place. */
function smooth(field: Float32Array, size: number, x: number, y: number) {
  const [x0, y0] = [Math.floor(x), Math.floor(y)];
  const at = (i: number, j: number) => field[((y0 + j) & (size - 1)) * size + ((x0 + i) & (size - 1))]!;
  const [fx, fy] = [x - x0, y - y0];
  return (at(0, 0) * (1 - fx) + at(1, 0) * fx) * (1 - fy) + (at(0, 1) * (1 - fx) + at(1, 1) * fx) * fy;
}

/** Jagged mountains all around, or hills on the land side and islands in the sea. */
function ring(theme: ThemeName): Ring {
  const size = 128;
  const field = noise(size, theme === "mountain" ? 51 : 52, theme === "mountain" ? 9 : 6, 4);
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
    // Low at both ends, so the front meets the ground and the back is never seen from the side.
    const rises = Math.min(1, part * 2.4) * (part > 0.99 ? 0 : 1);
    let y: number;
    if (theme === "mountain") {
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
  const shape = new THREE.BufferGeometry().setAttribute("position", new THREE.Float32BufferAttribute(corners, 3));
  shape.computeVertexNormals();
  const normals = Float32Array.from(shape.getAttribute("normal").array);
  shape.deleteAttribute("normal");
  shape.setAttribute("color", new THREE.Float32BufferAttribute(new Float32Array(corners.length), 3));
  return { shape, normals, heights: Float32Array.from({ length: corners.length / 3 }, (_, i) => corners[i * 3 + 1]!) };
}

const color = new THREE.Color();
const normal = new THREE.Vector3();

function light(ring: Ring, theme: ThemeName, sky: Sky) {
  const at = ring.shape.getAttribute("position");
  const colors = ring.shape.getAttribute("color") as THREE.BufferAttribute;
  const [forest, rock, snow] = (theme === "mountain" ? [0x3f6444, 0x7b7a80, 0xf4f7fb] : [0x7f8f52, 0xa88462, 0xa88462]).map((hex) => new THREE.Color(hex)) as [THREE.Color, THREE.Color, THREE.Color];
  for (let i = 0; i < at.count; i++) {
    normal.fromArray(ring.normals, i * 3);
    // The same for the three corners of a face, so its edges stay sharp.
    const first = i - (i % 3);
    const high = (ring.heights[first]! + ring.heights[first + 1]! + ring.heights[first + 2]!) / 3;
    color.copy(high > 128 - normal.y * 45 ? snow : high > 70 || normal.y < 0.6 ? rock : forest);
    const lit = Math.max(0, normal.dot(sky.toLight)) * sky.sunStrength * 0.42 + sky.fillStrength * 0.42 * (0.6 + 0.4 * normal.y);
    color.multiplyScalar(lit).multiply(tint.copy(sky.sunColor).lerp(sky.top, 0.35).lerp(WHITE, 0.45));
    const away = Math.hypot(at.getX(i), at.getZ(i));
    // Haze: more far away and close to the ground.
    const haze = Math.min(1, 0.26 + 0.3 * ((away - NEAR_M) / (FAR_M - NEAR_M)) + 0.4 * Math.max(0, 1 - ring.heights[i]! / 55));
    color.lerp(sky.horizon, haze);
    colors.setXYZ(i, color.r, color.g, color.b);
  }
  colors.needsUpdate = true;
}

const tint = new THREE.Color();
const WHITE = new THREE.Color(0xffffff);
