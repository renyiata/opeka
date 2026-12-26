import * as THREE from "three";
import type { ThemeName, TimeOfDay } from "./messages.ts";
import { mulberry } from "./random.ts";

interface Light {
  top: number;
  horizon: number;
  sun: number;
  /** Where the sun or moon is, in degrees. */
  height: number;
  side: number;
  strength: number;
  fill: number;
  ground: number;
  stars: number;
  clouds: number;
  cloud: number;
  /** For what has no light of its own, such as the sea. */
  brightness: number;
}

const LIGHTS: Record<TimeOfDay, Light> = {
  dawn: { top: 0x4a80c4, horizon: 0xffd9b8, sun: 0xffd2a0, height: 9, side: 32, strength: 2.8, fill: 2.1, ground: 0x9a8a76, stars: 0, clouds: 0.42, cloud: 0xffe6d8, brightness: 0.85 },
  midday: { top: 0x2272d0, horizon: 0xc3e0f2, sun: 0xfff4dc, height: 52, side: -42, strength: 3.3, fill: 1.7, ground: 0x8a8f70, stars: 0, clouds: 0.45, cloud: 0xffffff, brightness: 1 },
  sunset: { top: 0x2f55a8, horizon: 0xffb877, sun: 0xffb060, height: 8, side: -24, strength: 3.1, fill: 2.3, ground: 0x9a7a6a, stars: 0, clouds: 0.4, cloud: 0xffa58c, brightness: 0.85 },
  dusk: { top: 0x222c6e, horizon: 0xf0867c, sun: 0xff8560, height: 2.2, side: 27, strength: 1.7, fill: 2.1, ground: 0x6a5570, stars: 0.35, clouds: 0.42, cloud: 0xc05f90, brightness: 0.55 },
  night: { top: 0x070d24, horizon: 0x22335c, sun: 0xb4c8ff, height: 34, side: 25, strength: 1.7, fill: 1.5, ground: 0x2a3450, stars: 1, clouds: 0.35, cloud: 0x34456e, brightness: 0.25 },
};

/** On the coast, the sun is above the sea, which is always on the right. */
const COAST_SIDE = 27;
const SHADOWS_M = 46;
/** The middle of the shadows is ahead of the vehicle, because the camera looks there. */
const SHADOWS_AHEAD_M = 26;

/** The sky, the sun or moon, and the light on everything (VIEW-12). */
export class Sky {
  readonly group = new THREE.Group();
  /** Not in the group: shadows belong to the vehicle and not to the camera. */
  readonly sunLight = new THREE.DirectionalLight();
  readonly horizon = new THREE.Color();
  readonly top = new THREE.Color();
  readonly sunColor = new THREE.Color();
  readonly toSun = new THREE.Vector3();
  /** From a little higher than the sun looks, or a low one would light nothing. */
  readonly toLight = new THREE.Vector3();
  sunStrength = 1;
  fillStrength = 1;
  brightness = 1;
  isDark = false;
  private readonly fill = new THREE.HemisphereLight();
  private readonly stars: THREE.Points<THREE.BufferGeometry, THREE.PointsMaterial>;
  private readonly dome: THREE.Mesh<THREE.SphereGeometry, THREE.ShaderMaterial>;
  private readonly fog: THREE.Fog;
  private seconds = 0;

  constructor(scene: THREE.Scene, viewM: number, clouds: THREE.Texture) {
    this.fog = new THREE.Fog(0, viewM * 0.3, viewM * 1.02);
    scene.fog = this.fog;
    const material = new THREE.ShaderMaterial({
      side: THREE.BackSide,
      depthWrite: false,
      uniforms: {
        top: { value: this.top }, horizon: { value: this.horizon }, sun: { value: this.sunColor }, toSun: { value: this.toSun },
        clouds: { value: clouds }, cloud: { value: new THREE.Color() }, much: { value: 0 }, drift: { value: 0 },
      },
      vertexShader: "varying vec3 way; void main() { way = position; gl_Position = projectionMatrix * modelViewMatrix * vec4(position, 1.0); }",
      fragmentShader: `
        uniform vec3 top; uniform vec3 horizon; uniform vec3 sun; uniform vec3 toSun; uniform vec3 cloud;
        uniform sampler2D clouds; uniform float much; uniform float drift; varying vec3 way;
        void main() {
          vec3 w = normalize(way);
          float up = clamp(w.y, 0.0, 1.0);
          vec3 color = mix(horizon, top, pow(up, 0.42));
          float near = max(dot(w, toSun), 0.0);
          // Warm light around the sun, close to the ground more than above.
          color += sun * (0.20 * pow(near, 9.0) * (1.0 - up) + 0.45 * pow(near, 90.0));
          vec2 at = w.xz / (up + 0.16) * 0.13;
          float thick = texture2D(clouds, at + drift).z * 0.66 + texture2D(clouds, at * 2.7 - drift * 1.6).x * 0.34;
          float cover = smoothstep(1.0 - much, 1.32 - much, thick + 0.12) * smoothstep(0.015, 0.16, w.y);
          // Bright towards the sun and at the thin edges, darker in the middle.
          vec3 lit = cloud * (0.80 + 0.30 * (1.0 - cover)) + sun * 0.5 * pow(near, 5.0);
          color = mix(color, lit, cover * 0.86);
          // Larger than the real one, and seen through thin clouds.
          float disc = smoothstep(0.99905, 0.99935, near) * step(0.0, w.y) * (1.0 - 0.45 * cover);
          color = mix(color, mix(sun, vec3(1.0), 0.55) * 1.5, disc);
          gl_FragColor = vec4(color, 1.0);
          #include <tonemapping_fragment>
          #include <colorspace_fragment>
        }`,
    });
    this.dome = new THREE.Mesh(new THREE.SphereGeometry(940, 32, 16), material);
    this.dome.renderOrder = -3;

    const random = mulberry(1);
    const places: number[] = [];
    for (let i = 0; i < 700; i++) {
      const up = 0.03 + 0.97 * random();
      const around = 2 * Math.PI * random();
      const flat = Math.sqrt(1 - up * up);
      places.push(900 * flat * Math.cos(around), 900 * up, 900 * flat * Math.sin(around));
    }
    this.stars = new THREE.Points(
      new THREE.BufferGeometry().setAttribute("position", new THREE.Float32BufferAttribute(places, 3)),
      new THREE.PointsMaterial({ color: 0xffffff, size: 1.6, sizeAttenuation: false, transparent: true, depthWrite: false, fog: false }),
    );
    this.stars.renderOrder = -2;
    this.group.add(this.dome, this.stars, this.fill);

    const { shadow } = this.sunLight;
    this.sunLight.castShadow = true;
    shadow.mapSize.set(2048, 2048);
    Object.assign(shadow.camera, { left: -SHADOWS_M, right: SHADOWS_M, top: SHADOWS_M, bottom: -SHADOWS_M, near: 1, far: 260 });
    shadow.bias = -0.0006;
    shadow.normalBias = 0.05;
    scene.add(this.group, this.sunLight, this.sunLight.target);
  }

  set(theme: ThemeName, time: TimeOfDay) {
    const light = LIGHTS[time];
    this.isDark = time === "night" || time === "dusk";
    const up = (light.height * Math.PI) / 180;
    const side = ((theme === "coast" ? COAST_SIDE : light.side) * Math.PI) / 180;
    this.toSun.set(Math.sin(side) * Math.cos(up), Math.sin(up), -Math.cos(side) * Math.cos(up));
    this.toLight.copy(this.toSun).setY(Math.max(this.toSun.y, 0.36)).normalize();
    this.top.setHex(light.top);
    this.horizon.setHex(light.horizon);
    this.sunColor.setHex(light.sun);
    this.sunStrength = light.strength;
    this.fillStrength = light.fill;
    this.brightness = light.brightness;
    this.fog.color.copy(this.horizon);
    // The light is whiter than the sun looks, or everything would have one color.
    this.sunLight.color.copy(this.sunColor).lerp(new THREE.Color(0xffffff), 0.35);
    this.sunLight.intensity = light.strength;
    this.fill.color.setHex(light.top).lerp(new THREE.Color(0xffffff), this.isDark ? 0.25 : 0.5);
    this.fill.groundColor.setHex(light.ground);
    this.fill.intensity = light.fill;
    this.dome.material.uniforms.cloud!.value.setHex(light.cloud);
    this.dome.material.uniforms.much!.value = light.clouds;
    this.stars.material.opacity = light.stars;
    this.stars.visible = light.stars > 0;
  }

  /** Without shadows the light stays the same, so nothing has to be prepared again in the middle of a ride. */
  showShadows(on: boolean) {
    this.sunLight.shadow.intensity = on ? 1 : 0;
    this.sunLight.shadow.autoUpdate = on;
  }

  update(seconds: number, heading: number) {
    this.seconds += seconds;
    this.dome.material.uniforms.drift!.value = (this.seconds * 0.0011) % 1;
    const { target } = this.sunLight;
    target.position.set(Math.sin(heading) * SHADOWS_AHEAD_M, 0, -Math.cos(heading) * SHADOWS_AHEAD_M);
    this.sunLight.position.copy(this.toLight).multiplyScalar(130).add(target.position);
  }

  /** Only the sky, for what shines on the vehicle. */
  picture(): THREE.Scene {
    const scene = new THREE.Scene();
    scene.add(this.dome.clone());
    return scene;
  }
}
