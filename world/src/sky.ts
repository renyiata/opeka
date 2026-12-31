import * as THREE from "three";
import { type Air as SharedAir, GLOW, GRADES } from "./air.ts";
import type { ThemeName, TimeOfDay, Weather } from "./messages.ts";
import { type Preset, SHADOWS_M } from "./options.ts";
import { mulberry } from "./random.ts";

interface Light {
  top: number;
  horizon: number;
  sun: number;
  /** The height of the sun or moon, in degrees. */
  height: number;
  side: number;
  strength: number;
  fill: number;
  ground: number;
  stars: number;
  clouds: number;
  cloud: number;
  /** The brightness of objects without lighting, such as the sea. */
  brightness: number;
  /**
   * Values for drawn skies: the color between horizon and top, the strength of the glow around the sun, a warmer sun,
   * and cooler light from above and below.
   */
  middle: number;
  glow: number;
  warm: number;
  cool: number;
  /** The amount of mist near the ground. */
  mist: number;
}

const LIGHTS: Record<TimeOfDay, Light> = {
  dawn: { top: 0x4a80c4, horizon: 0xffd9b8, sun: 0xffd2a0, height: 9, side: 32, strength: 2.8, fill: 2.1, ground: 0x9a8a76, stars: 0, clouds: 0.42, cloud: 0xffe6d8, brightness: 0.85, middle: 0xf0c4c0, glow: 0.9, warm: 0.6, cool: 0.6, mist: 0.5 },
  midday: { top: 0x2272d0, horizon: 0xc3e0f2, sun: 0xfff4dc, height: 52, side: -42, strength: 3.3, fill: 1.7, ground: 0x8a8f70, stars: 0, clouds: 0.45, cloud: 0xffffff, brightness: 1, middle: 0x74aee6, glow: 0.2, warm: 0.1, cool: 0.15, mist: 0.16 },
  sunset: { top: 0x2f55a8, horizon: 0xffb877, sun: 0xffb060, height: 8, side: -24, strength: 3.1, fill: 2.3, ground: 0x9a7a6a, stars: 0, clouds: 0.4, cloud: 0xffa58c, brightness: 0.85, middle: 0xe2a08c, glow: 0.8, warm: 0.7, cool: 0.6, mist: 0.36 },
  dusk: { top: 0x222c6e, horizon: 0xf0867c, sun: 0xff8560, height: 2.2, side: 27, strength: 1.7, fill: 2.1, ground: 0x6a5570, stars: 0.35, clouds: 0.42, cloud: 0xc05f90, brightness: 0.55, middle: 0x8a4f92, glow: 0.8, warm: 0.5, cool: 0.4, mist: 0.36 },
  night: { top: 0x070d24, horizon: 0x22335c, sun: 0xb4c8ff, height: 34, side: 25, strength: 1.7, fill: 1.5, ground: 0x2a3450, stars: 1, clouds: 0.35, cloud: 0x34456e, brightness: 0.25, middle: 0x131d40, glow: 0.12, warm: 0, cool: 0, mist: 0.3 },
};

/** How the weather changes the light of the day (VIEW-12). Shares go from 0 to 1. */
interface Air {
  /** How far the colors of the sky and the horizon turn gray. */
  grey: number;
  sun: number;
  fill: number;
  shadow: number;
  /** The brightness of the light around the sun and of its reflection in the water. */
  glare: number;
  /** Null keeps the clouds of that time of day. */
  clouds: number | null;
  /**
   * Where fog begins and where it hides everything, as shares of the view distance. It must end before the last thing
   * that is drawn.
   */
  from: number;
  to: number;
  /** The haze on distant scenery. */
  haze: number;
}
const AIR: Record<Weather, Air> = {
  clear: { grey: 0, sun: 1, fill: 1, shadow: 1, glare: 1, clouds: null, from: 0.3, to: 0.95, haze: 0 },
  cloudy: { grey: 0.62, sun: 0.42, fill: 1.3, shadow: 0.5, glare: 0.12, clouds: 0.86, from: 0.22, to: 0.93, haze: 0.15 },
  fog: { grey: 0.75, sun: 0.34, fill: 1.35, shadow: 0.35, glare: 0.18, clouds: 0, from: 0.05, to: 0.62, haze: 0.93 },
  rain: { grey: 0.82, sun: 0.22, fill: 1.2, shadow: 0.3, glare: 0.05, clouds: 0.95, from: 0.1, to: 0.8, haze: 0.55 },
  snow: { grey: 0.78, sun: 0.55, fill: 1.35, shadow: 0.45, glare: 0.1, clouds: 0.95, from: 0.08, to: 0.72, haze: 0.65 },
};
/** A city with a bright sky instead of a dark night. */
const NEON_NIGHT = { top: 0x0b0824, horizon: 0x4a2468, sun: 0x9aa4ff, strength: 1.1, fill: 2.1, ground: 0x43265c, cloud: 0x3c2458, middle: 0x241246, glow: 0.1 };

/** On the coast, the sun is above the sea, which is always on the right. */
const COAST_SIDE = 27;
/** The center of the shadow map is ahead of the vehicle, because the camera looks there. */
const SHADOWS_AHEAD_M = 26;

/** The color of shadows when the sun is low. */
const COOL = new THREE.Color(0x6f7fae);
const luminance = ({ r, g, b }: THREE.Color) => 0.2126 * r + 0.7152 * g + 0.0722 * b;

/** The sky, the sun or moon, and the light on everything (VIEW-12). */
export class Sky {
  readonly group = new THREE.Group();
  /** Not in the group, because shadows belong to the vehicle and not to the camera. */
  readonly sunLight = new THREE.DirectionalLight();
  readonly horizon = new THREE.Color();
  readonly top = new THREE.Color();
  readonly sunColor = new THREE.Color();
  readonly toSun = new THREE.Vector3();
  /** The light comes from a little higher than the visible sun, or a low sun would light nothing. */
  readonly toLight = new THREE.Vector3();
  sunStrength = 1;
  fillStrength = 1;
  brightness = 1;
  isDark = false;
  isHazy = false;
  /** Whether snow lies on the land, also far away. */
  isWhite = false;
  /** The distance beyond which nothing is visible. */
  seenM = 0;
  glare = 1;
  haze = 0;
  /** The sun's part of the haze and the sky, for baked lighting: see far.ts. */
  readonly hazeSun = new THREE.Color();
  private viewM = 400;
  private readonly air: SharedAir;
  private readonly right = new THREE.Vector3();
  private readonly above = new THREE.Vector3();
  private shadow = 1;
  private hasShadows = true;
  private readonly fill = new THREE.HemisphereLight();
  private readonly stars: THREE.Points<THREE.BufferGeometry, THREE.PointsMaterial>;
  private readonly dome: THREE.Mesh<THREE.SphereGeometry, THREE.ShaderMaterial>;
  private readonly fog: THREE.Fog;
  private seconds = 0;

  constructor(scene: THREE.Scene, clouds: THREE.Texture, air: SharedAir) {
    this.air = air;
    this.fog = new THREE.Fog(0);
    scene.fog = this.fog;
    const material = new THREE.ShaderMaterial({
      side: THREE.BackSide,
      depthWrite: false,
      uniforms: {
        top: { value: this.top }, horizon: { value: this.horizon }, sun: { value: this.sunColor }, toSun: { value: this.toSun },
        clouds: { value: clouds }, cloud: { value: new THREE.Color() }, much: { value: 0 }, glare: { value: 1 }, drift: { value: 0 },
        middle: { value: new THREE.Color() }, rich: { value: 1 }, hazeSun: { value: this.hazeSun }, glow: { value: 0 }, gradeTint: air.gradeTint, gradeMore: air.gradeMore,
      },
      vertexShader: "varying vec3 way; void main() { way = position; gl_Position = projectionMatrix * modelViewMatrix * vec4(position, 1.0); }",
      fragmentShader: `
        uniform vec3 top; uniform vec3 horizon; uniform vec3 sun; uniform vec3 toSun; uniform vec3 cloud;
        uniform sampler2D clouds; uniform float much; uniform float drift; uniform float glare; varying vec3 way;
        uniform vec3 middle; uniform float rich; uniform vec3 hazeSun; uniform float glow;
        ${GLOW}
        void main() {
          vec3 w = normalize(way);
          float up = clamp(w.y, 0.0, 1.0);
          vec3 color = mix(horizon, top, pow(up, 0.42));
          // Three colors, one over the other.
          color = mix(color, mix(mix(horizon, middle, smoothstep(0.0, 0.17, up)), top, smoothstep(0.08, 0.62, up)), rich);
          float near = max(dot(w, toSun), 0.0);
          // Warm light around the sun, close to the ground more than above.
          color += hazeSun * glowOf(near) * (1.0 - up) + glare * sun * (0.45 * pow(near, 90.0) + glow * 0.30 * pow(near, 26.0));
          vec2 at = w.xz / (up + 0.16) * 0.13;
          float thick = texture2D(clouds, at + drift).z * 0.66 + texture2D(clouds, at * 2.7 - drift * 1.6).x * 0.34;
          float cover = smoothstep(1.0 - much, 1.32 - much, thick + 0.12) * smoothstep(0.015, 0.16, w.y);
          // Bright towards the sun and at the thin edges, darker in the middle.
          vec3 lit = cloud * (0.80 + 0.30 * (1.0 - cover)) + glare * sun * 0.5 * pow(near, 5.0);
          color = mix(color, lit, cover * 0.86);
          // Larger than the real one, and seen through thin clouds.
          float disc = smoothstep(0.99905, 0.99935, near) * step(0.0, w.y) * (1.0 - 0.45 * cover) * smoothstep(0.15, 0.6, glare);
          color = mix(color, mix(sun, vec3(1.0), 0.55) * 1.5, disc);
          gl_FragColor = vec4(color, 1.0);
          #include <tonemapping_fragment>
          #include <colorspace_fragment>
          // Without this, slow changes of color would show as bands.
          gl_FragColor.rgb += (fract(sin(dot(gl_FragCoord.xy, vec2(12.9898, 78.233))) * 43758.5453) - 0.5) / 160.0;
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
    const half = SHADOWS_M / 2;
    Object.assign(shadow.camera, { left: -half, right: half, top: half, bottom: -half, near: 1, far: 260 });
    shadow.bias = -0.0006;
    shadow.normalBias = 0.05;
    scene.add(this.group, this.sunLight, this.sunLight.target);
  }

  /** Call this before a ride. Without a shadow map no material samples shadows. */
  setPreset({ shadowMap, viewM }: Preset) {
    this.viewM = viewM;
    const { shadow } = this.sunLight;
    this.sunLight.castShadow = shadowMap > 0;
    if (shadowMap > 0 && shadow.mapSize.x !== shadowMap) {
      shadow.mapSize.set(shadowMap, shadowMap);
      shadow.map?.dispose();
      shadow.map = null;
    }
  }

  set(theme: ThemeName, time: TimeOfDay, weather: Weather, isRich = true, isHazed = true) {
    const light = theme === "neon" ? { ...LIGHTS[time], ...NEON_NIGHT } : LIGHTS[time];
    const air = AIR[weather];
    [this.isHazy, this.glare, this.haze, this.shadow] = [weather !== "clear" && weather !== "cloudy", air.glare, air.haze, air.shadow];
    this.isDark = time === "night" || time === "dusk";
    const up = (light.height * Math.PI) / 180;
    const side = ((theme === "coast" ? COAST_SIDE : light.side) * Math.PI) / 180;
    this.toSun.set(Math.sin(side) * Math.cos(up), Math.sin(up), -Math.cos(side) * Math.cos(up));
    this.toLight.copy(this.toSun).setY(Math.max(this.toSun.y, 0.36)).normalize();
    this.top.setHex(light.top);
    this.horizon.setHex(light.horizon);
    this.sunColor.setHex(light.sun);
    // The gray is as bright as the sky was, and a little warmer at the horizon.
    const grey = new THREE.Color().setScalar(0.35 * luminance(this.top) + 0.65 * luminance(this.horizon));
    this.horizon.lerp(grey, air.grey);
    this.top.lerp(weather === "fog" ? this.horizon : grey.multiplyScalar(0.8), air.grey);
    this.sunColor.lerp(new THREE.Color().setScalar(luminance(this.sunColor)), air.grey * 0.6);
    this.fog.near = this.viewM * air.from;
    this.fog.far = this.seenM = this.viewM * air.to;
    const rich = isRich ? 1 : 0;
    const warm = rich * (1 - air.grey);
    this.hazeSun.copy(this.sunColor).multiplyScalar(air.glare * (0.2 + 0.22 * light.glow * rich));
    const { reach, hazeSun, hazeToSun, hazeLow, gradeTint, gradeMore } = this.air;
    reach.value.set(this.fog.near, this.fog.far);
    hazeSun.value.copy(this.hazeSun).multiplyScalar(isHazed ? 1 : 0);
    hazeToSun.value.copy(this.toSun);
    hazeLow.value.set(isHazed ? Math.min(0.75, light.mist + 0.4 * air.haze) : 0, 7);
    const grade = GRADES[theme];
    gradeTint.value.setRGB(...(isHazed ? grade.tint : [0, 0, 0] as const));
    gradeMore.value.set(...(isHazed ? [grade.color, grade.contrast] as const : [0, 0] as const));
    this.isWhite = weather === "snow";
    this.sunStrength = light.strength * air.sun;
    this.fillStrength = light.fill * air.fill;
    this.brightness = light.brightness * (weather === "clear" ? 1 : weather === "rain" ? 0.7 : 0.85);
    this.showShadows(this.hasShadows);
    this.fog.color.copy(this.horizon);
    // The light is whiter than the visible sun, or everything would have one color.
    this.sunLight.color.copy(this.sunColor).lerp(new THREE.Color(0xffffff), 0.35 - 0.25 * light.warm * warm);
    this.sunLight.intensity = this.sunStrength * (1 + 0.12 * light.warm * warm);
    this.fill.color.copy(this.top).lerp(new THREE.Color(0xffffff), this.isDark ? 0.25 : 0.5 - 0.2 * light.cool * warm);
    this.fill.groundColor.setHex(light.ground).lerp(COOL, 0.45 * light.cool * warm);
    if (this.isWhite) this.fill.groundColor.lerp(this.horizon, 0.5);
    this.fill.intensity = this.fillStrength;
    this.dome.material.uniforms.cloud!.value.setHex(light.cloud).lerp(grey, air.grey * 0.8);
    this.dome.material.uniforms.much!.value = air.clouds ?? (theme === "plains" ? light.clouds + 0.12 : light.clouds);
    this.dome.material.uniforms.glare!.value = air.glare;
    this.dome.material.uniforms.glow!.value = light.glow * rich;
    this.dome.material.uniforms.rich!.value = rich * (1 - air.grey);
    this.dome.material.uniforms.middle!.value.setHex(light.middle);
    this.stars.material.opacity = light.stars;
    this.stars.visible = light.stars > 0 && weather === "clear";
  }

  /** Without shadows the light setup stays the same, so no shader has to be compiled during a ride. */
  showShadows(on: boolean) {
    this.hasShadows = on;
    this.sunLight.shadow.intensity = on ? this.shadow : 0;
    this.sunLight.shadow.autoUpdate = on;
  }

  /** `x`, `y` and `z` are the position of the vehicle on the road. */
  update(seconds: number, heading: number, x: number, y: number, z: number) {
    this.seconds += seconds;
    this.dome.material.uniforms.drift!.value = (this.seconds * 0.0011) % 1;
    const { target } = this.sunLight;
    target.position.set(Math.sin(heading) * SHADOWS_AHEAD_M, 0, -Math.cos(heading) * SHADOWS_AHEAD_M);
    // Moves only in whole texels of the shadow map, or the edges of shadows would crawl.
    this.right.set(this.toLight.z, 0, -this.toLight.x).normalize();
    this.above.crossVectors(this.toLight, this.right);
    const step = SHADOWS_M / this.sunLight.shadow.mapSize.x;
    for (const axis of [this.right, this.above]) {
      const at = axis.x * (x + target.position.x) + axis.y * (y + target.position.y) + axis.z * (z + target.position.z);
      target.position.addScaledVector(axis, Math.round(at / step) * step - at);
    }
    this.sunLight.position.copy(this.toLight).multiplyScalar(130).add(target.position);
  }

  /** A scene with only the sky, for the reflections on the vehicle. */
  picture(): THREE.Scene {
    const scene = new THREE.Scene();
    scene.add(this.dome.clone());
    return scene;
  }
}
