import * as THREE from "three";
import type { ThemeName, Weather } from "./messages.ts";
import { mulberry } from "./random.ts";

const DUST = 70;
const SPECKS = 90;
const DUST_S = 1.5;
const BOX_M = 34;

/** The amount of dust: more on earth and gravel than on asphalt, and none in the air or in the city. */
const DUSTY: Partial<Record<ThemeName, number>> = { mountain: 0.34, forest: 0.42, platformer: 0.24, plains: 0.26, kart: 0, neon: 0, city: 0 };

/**
 * Dust behind the wheels, or spray in rain and snow, and specks in the air close to the camera. They are the first to
 * be left out (VIEW-14).
 */
export class Particles {
  readonly group = new THREE.Group();
  private readonly dust = points(DUST, 0.5);
  private readonly specks = points(SPECKS, 0.05);
  /** Position, velocity and age of each particle. No objects are created during a frame. */
  private readonly ages = new Float32Array(DUST).fill(DUST_S);
  private readonly speeds = new Float32Array(DUST * 3);
  private readonly random = mulberry(61);
  private next = 0;
  private due = 0;
  private strength = 1;

  constructor() {
    const at = this.specks.geometry.getAttribute("position") as THREE.BufferAttribute;
    for (let i = 0; i < SPECKS; i++) at.setXYZ(i, (this.random() - 0.5) * BOX_M, this.random() * 9, (this.random() - 0.5) * BOX_M - 8);
    (this.specks.geometry.getAttribute("fade") as THREE.BufferAttribute).array.fill(0.7);
    this.group.add(this.specks, this.dust);
  }

  set(theme: ThemeName, isDark: boolean, light: THREE.Color, weather: Weather) {
    const isSpray = weather === "rain" || weather === "snow";
    this.strength = isSpray ? 0.2 : (DUSTY[theme] ?? 0.13);
    this.specks.visible = !isSpray;
    this.dust.material.uniforms.size!.value = isSpray ? 0.75 : 0.5;
    (this.dust.material.uniforms.color!.value as THREE.Color).setHex(isSpray ? 0xdfe6ee : 0xcbb594).lerp(light, 0.4).multiplyScalar(isDark ? 0.3 : 0.95);
    // Seeds in the sunlight by day, and fireflies at night.
    (this.specks.material.uniforms.color!.value as THREE.Color).setHex(isDark ? 0xe8ff8a : 0xfff4d0);
    this.specks.material.uniforms.size!.value = isDark ? 0.09 : 0.06;
  }

  /** The world moves back by `dx, dy, dz` while the vehicle stays in place. */
  update(seconds: number, speed: number, dx: number, dy: number, dz: number, heading: number) {
    if (seconds <= 0) return;
    const at = this.dust.geometry.getAttribute("position") as THREE.BufferAttribute;
    const fade = this.dust.geometry.getAttribute("fade") as THREE.BufferAttribute;
    this.due += seconds * (speed > 2 ? DUST / DUST_S : 0);
    for (; this.due >= 1; this.due--) {
      const i = this.next;
      this.next = (this.next + 1) % DUST;
      const side = (i % 2 === 0 ? -0.8 : 0.8) + (this.random() - 0.5) * 0.3;
      at.setXYZ(i, Math.cos(heading) * side - Math.sin(heading) * 1.8, 0.15, Math.sin(heading) * side + Math.cos(heading) * 1.8);
      this.speeds.set([(this.random() - 0.5) * 1.4, 0.35 + this.random() * 0.6, (this.random() - 0.5) * 1.4], i * 3);
      this.ages[i] = 0;
    }
    for (let i = 0; i < DUST; i++) {
      this.ages[i]! += seconds;
      const old = this.ages[i]! / DUST_S;
      fade.setX(i, old >= 1 ? 0 : this.strength * (1 - old) * Math.min(1, old * 8));
      if (old >= 1) continue;
      at.setXYZ(i, at.getX(i) - dx + this.speeds[i * 3]! * seconds, at.getY(i) - dy + this.speeds[i * 3 + 1]! * seconds, at.getZ(i) - dz + this.speeds[i * 3 + 2]! * seconds);
    }
    at.needsUpdate = fade.needsUpdate = true;
    const specks = this.specks.geometry.getAttribute("position") as THREE.BufferAttribute;
    const wrap = (value: number, middle: number) => ((((value - middle + BOX_M / 2) % BOX_M) + BOX_M) % BOX_M) + middle - BOX_M / 2;
    for (let i = 0; i < SPECKS; i++) specks.setXYZ(i, wrap(specks.getX(i) - dx + seconds * 0.4, 0), specks.getY(i), wrap(specks.getZ(i) - dz, -8));
    specks.needsUpdate = true;
  }
}

/** Soft round dots that get smaller with the distance. */
function points(count: number, size: number) {
  const shape = new THREE.BufferGeometry()
    .setAttribute("position", new THREE.BufferAttribute(new Float32Array(count * 3), 3))
    .setAttribute("fade", new THREE.BufferAttribute(new Float32Array(count), 1));
  const material = new THREE.ShaderMaterial({
    transparent: true,
    depthWrite: false,
    uniforms: { color: { value: new THREE.Color(0xffffff) }, size: { value: size }, high: { value: 800 } },
    vertexShader: `
      attribute float fade; uniform float size; uniform float high; varying float shown;
      void main() {
        vec4 at = modelViewMatrix * vec4(position, 1.0);
        shown = fade * smoothstep(1.0, 4.0, -at.z);
        gl_Position = projectionMatrix * at;
        gl_PointSize = min(90.0, size * high / max(0.1, -at.z));
      }`,
    fragmentShader: `
      uniform vec3 color; varying float shown;
      void main() {
        float inside = 1.0 - smoothstep(0.1, 0.5, length(gl_PointCoord - 0.5));
        gl_FragColor = vec4(color, shown * inside);
        #include <tonemapping_fragment>
        #include <colorspace_fragment>
      }`,
  });
  const made = new THREE.Points(shape, material);
  made.frustumCulled = false;
  made.renderOrder = 2;
  return made;
}
