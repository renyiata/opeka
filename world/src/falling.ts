import * as THREE from "three";
import type { Weather } from "./messages.ts";
import { mulberry } from "./random.ts";

const MOST = 1300;
/**
 * The part of the drops or flakes that is drawn, for each level of quality.ts. They are reduced before anything else
 * (VIEW-14).
 */
const PARTS = [1, 0.5, 0.25, 0.25, 0.2];
/** They fall in this box, which moves with the camera. */
const BOX = new THREE.Vector3(30, 15, 34);
/** The speed at which they fall, and the sideways speed from the wind. */
const RAIN = { fall: 13, wind: 1.6 };
const SNOW = { fall: 1.5, wind: 0.7 };
/** A drop is drawn as long as the distance it moves in this time. */
const STREAK_S = 0.034;

/** Rain and snow (VIEW-12). The GPU moves everything, in one draw call. */
export class Falling {
  readonly mesh: THREE.Mesh<THREE.BufferGeometry, THREE.ShaderMaterial>;
  private weather: Weather = "clear";
  /** The distance they have moved, in boxes. Only the fraction is kept, so it never grows. */
  private readonly moved = new THREE.Vector3();
  private readonly speed = new THREE.Vector3();

  constructor() {
    const random = mulberry(71);
    const [homes, corners, index] = [new Float32Array(MOST * 16), new Float32Array(MOST * 8), new Uint32Array(MOST * 6)];
    for (let i = 0; i < MOST; i++) {
      const home = [random(), random(), random(), random()];
      for (let k = 0; k < 4; k++) homes.set(home, (i * 4 + k) * 4);
      corners.set([-1, 0, 1, 0, -1, 1, 1, 1], i * 8);
      index.set([0, 1, 2, 1, 3, 2].map((k) => i * 4 + k), i * 6);
    }
    const shape = new THREE.BufferGeometry()
      .setAttribute("position", new THREE.BufferAttribute(new Float32Array(MOST * 12), 3))
      .setAttribute("home", new THREE.BufferAttribute(homes, 4))
      .setAttribute("corner", new THREE.BufferAttribute(corners, 2))
      .setIndex(new THREE.BufferAttribute(index, 1));
    const material = new THREE.ShaderMaterial({
      transparent: true,
      depthWrite: false,
      side: THREE.DoubleSide,
      uniforms: {
        box: { value: BOX }, moved: { value: this.moved }, middle: { value: new THREE.Vector3() }, streak: { value: new THREE.Vector3() },
        isSnow: { value: 0 }, seconds: { value: 0 }, color: { value: new THREE.Color() }, strength: { value: 1 },
      },
      vertexShader: `
        attribute vec4 home; attribute vec2 corner;
        uniform vec3 box; uniform vec3 moved; uniform vec3 middle; uniform vec3 streak; uniform float isSnow; uniform float seconds;
        varying vec2 at; varying float shown;
        void main() {
          // Each has a place in the world. The box only decides which of them are near enough.
          vec3 part = fract(home.xyz + moved - middle / box);
          vec3 here = middle + (part - 0.5) * box;
          here.xz += isSnow * 0.35 * vec2(sin(seconds * 1.3 + home.w * 40.0), cos(seconds * 1.1 + home.w * 70.0));
          vec4 eye = viewMatrix * vec4(here, 1.0);
          vec3 edge = min(part, 1.0 - part) * box;
          shown = smoothstep(0.0, 2.5, min(edge.x, edge.z)) * smoothstep(0.8, 2.5, -eye.z);
          float size = isSnow > 0.5 ? 0.028 + 0.032 * home.w : 0.007 + 0.006 * home.w;
          if (isSnow > 0.5) eye.xy += (corner - vec2(0.0, 0.5)) * vec2(1.0, 2.0) * size;
          else {
            vec3 way = (viewMatrix * vec4(streak * (0.7 + 0.6 * home.w), 0.0)).xyz;
            eye.xyz += way * corner.y + normalize(cross(way, eye.xyz)) * corner.x * size;
          }
          at = corner;
          gl_Position = projectionMatrix * eye;
        }`,
      fragmentShader: `
        uniform vec3 color; uniform float strength; uniform float isSnow; varying vec2 at; varying float shown;
        void main() {
          float flake = 1.0 - smoothstep(0.35, 1.0, length(vec2(at.x, at.y * 2.0 - 1.0)));
          float drop = (1.0 - at.x * at.x) * smoothstep(0.0, 0.5, at.y) * smoothstep(1.0, 0.7, at.y);
          gl_FragColor = vec4(color, strength * shown * mix(drop, flake, isSnow));
          #include <tonemapping_fragment>
          #include <colorspace_fragment>
        }`,
    });
    this.mesh = new THREE.Mesh(shape, material);
    this.mesh.frustumCulled = false;
    this.mesh.renderOrder = 3;
    this.mesh.visible = false;
  }

  /** `light` is the color of the horizon. */
  set(weather: Weather, light: THREE.Color, isDark: boolean) {
    this.weather = weather;
    this.mesh.visible = weather === "rain" || weather === "snow";
    const { isSnow, color, strength } = this.mesh.material.uniforms;
    isSnow!.value = weather === "snow" ? 1 : 0;
    (color!.value as THREE.Color).copy(light).lerp(new THREE.Color(0xffffff), isDark ? 0.3 : 0.6);
    strength!.value = weather === "snow" ? 0.9 : isDark ? 0.3 : 0.42;
  }

  /** The number that is drawn. */
  get count() {
    return this.mesh.visible ? this.mesh.geometry.drawRange.count / 6 : 0;
  }

  /** `most` is the limit of the preset. */
  thin(level: number, most = MOST) {
    // Always draws the same ones, so none of them jumps.
    this.mesh.geometry.setDrawRange(0, Math.floor(Math.min(MOST, most) * PARTS[level]!) * 6);
  }

  /** The world moves back by `dx, dy, dz`, and they fall in it. `ahead` is the view direction. */
  update(seconds: number, dx: number, dy: number, dz: number, camera: THREE.Vector3, heading: number) {
    if (!this.mesh.visible) return;
    const { fall, wind } = this.weather === "snow" ? SNOW : RAIN;
    const { middle, streak, seconds: time } = this.mesh.material.uniforms;
    if (seconds > 0) {
      const { moved } = this;
      const part = (value: number) => value - Math.floor(value);
      moved.set(part(moved.x + (wind * seconds - dx) / BOX.x), part(moved.y - (fall * seconds + dy) / BOX.y), part(moved.z - dz / BOX.z));
      // A jump to another place, for example at the start of a ride, doesn't count as speed.
      if (Math.hypot(dx, dz) < 60 * seconds) this.speed.set(dx, dy, dz).divideScalar(seconds);
      time!.value = (time!.value + seconds) % 3600;
    }
    (streak!.value as THREE.Vector3).set(wind - this.speed.x, -fall - this.speed.y, -this.speed.z).multiplyScalar(STREAK_S);
    (middle!.value as THREE.Vector3).set(camera.x + Math.sin(heading) * 13, camera.y + 1, camera.z - Math.cos(heading) * 13);
  }
}
