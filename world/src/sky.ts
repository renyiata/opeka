import * as THREE from "three";
import type { TimeOfDay } from "./messages.ts";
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
}

const LIGHTS: Record<TimeOfDay, Light> = {
  dawn: { top: 0x5b7fae, horizon: 0xf6cdb0, sun: 0xffd9b0, height: 9, side: 35, strength: 2.0, fill: 1.3, ground: 0x7d7468, stars: 0.12 },
  midday: { top: 0x2f7fd6, horizon: 0xcfe6f5, sun: 0xfff6e2, height: 58, side: -40, strength: 3.0, fill: 1.6, ground: 0x8a8f78, stars: 0 },
  sunset: { top: 0x3b3f7a, horizon: 0xff9a5c, sun: 0xffa050, height: 5, side: -22, strength: 2.2, fill: 1.0, ground: 0x6b4d4a, stars: 0.05 },
  night: { top: 0x060a1c, horizon: 0x1d2a4a, sun: 0xaec4ff, height: 32, side: 25, strength: 0.7, fill: 0.75, ground: 0x1a2030, stars: 1 },
};

/** The sky, the sun or moon, and the light on everything (VIEW-12). */
export class Sky {
  readonly group = new THREE.Group();
  private readonly sun = new THREE.DirectionalLight();
  private readonly fill = new THREE.HemisphereLight();
  private readonly stars: THREE.Points<THREE.BufferGeometry, THREE.PointsMaterial>;
  private readonly dome: THREE.ShaderMaterial;
  private readonly fog: THREE.Fog;
  isDark = false;

  constructor(scene: THREE.Scene, viewM: number) {
    this.fog = new THREE.Fog(0, viewM * 0.35, viewM);
    scene.fog = this.fog;
    this.dome = new THREE.ShaderMaterial({
      side: THREE.BackSide,
      depthWrite: false,
      uniforms: {
        top: { value: new THREE.Color() },
        horizon: { value: new THREE.Color() },
        sun: { value: new THREE.Color() },
        toSun: { value: new THREE.Vector3() },
      },
      vertexShader: "varying vec3 way; void main() { way = position; gl_Position = projectionMatrix * modelViewMatrix * vec4(position, 1.0); }",
      fragmentShader: `
        uniform vec3 top; uniform vec3 horizon; uniform vec3 sun; uniform vec3 toSun; varying vec3 way;
        void main() {
          vec3 w = normalize(way);
          vec3 color = mix(horizon, top, pow(clamp(w.y, 0.0, 1.0), 0.55));
          float near = max(dot(w, toSun), 0.0);
          color += sun * (smoothstep(0.9990, 0.9994, near) + 0.35 * pow(near, 60.0)) * step(0.0, w.y);
          gl_FragColor = vec4(color, 1.0);
          #include <tonemapping_fragment>
          #include <colorspace_fragment>
        }`,
    });
    const dome = new THREE.Mesh(new THREE.SphereGeometry(900, 32, 16), this.dome);
    dome.renderOrder = -2;

    const random = mulberry(1);
    const places: number[] = [];
    for (let i = 0; i < 700; i++) {
      const up = 0.03 + 0.97 * random();
      const around = 2 * Math.PI * random();
      const flat = Math.sqrt(1 - up * up);
      places.push(850 * flat * Math.cos(around), 850 * up, 850 * flat * Math.sin(around));
    }
    this.stars = new THREE.Points(
      new THREE.BufferGeometry().setAttribute("position", new THREE.Float32BufferAttribute(places, 3)),
      new THREE.PointsMaterial({ color: 0xffffff, size: 1.6, sizeAttenuation: false, transparent: true, depthWrite: false, fog: false }),
    );
    this.stars.renderOrder = -1;
    this.group.add(dome, this.stars, this.sun, this.sun.target, this.fill);
    scene.add(this.group);
  }

  set(time: TimeOfDay) {
    const light = LIGHTS[time];
    this.isDark = time === "night";
    const up = (light.height * Math.PI) / 180;
    const side = (light.side * Math.PI) / 180;
    const toSun = new THREE.Vector3(Math.sin(side) * Math.cos(up), Math.sin(up), -Math.cos(side) * Math.cos(up));
    this.dome.uniforms.top!.value.setHex(light.top);
    this.dome.uniforms.horizon!.value.setHex(light.horizon);
    this.dome.uniforms.sun!.value.setHex(light.sun);
    this.dome.uniforms.toSun!.value.copy(toSun);
    this.fog.color.setHex(light.horizon);
    this.sun.color.setHex(light.sun);
    this.sun.intensity = light.strength;
    // From a little higher than it looks, or a low sun lights nothing.
    this.sun.position.copy(toSun).setY(Math.max(toSun.y, 0.35)).multiplyScalar(100);
    this.fill.color.setHex(light.top).lerp(new THREE.Color(0xffffff), this.isDark ? 0.25 : 0.55);
    this.fill.groundColor.setHex(light.ground);
    this.fill.intensity = light.fill;
    this.stars.material.opacity = light.stars;
    this.stars.visible = light.stars > 0;
  }
}
