import * as THREE from "three";
import { config } from "./config.ts";

/** A simple car. Its light trail is the only sign of effort, and there is no sign for missing the target (VIEW-10). */
export class Vehicle {
  readonly group = new THREE.Group();
  private readonly wheels: THREE.Mesh[] = [];
  private readonly glow: THREE.MeshBasicMaterial;
  private readonly lamps = new THREE.SpotLight(0xfff0d0, 0, 90, 0.5, 0.6, 1);
  private glowing = 0;

  constructor() {
    const paint = (color: number, emissive = 0) => new THREE.MeshLambertMaterial({ color, emissive, flatShading: true });
    const add = (size: [number, number, number], at: [number, number, number], material: THREE.Material) => {
      const mesh = new THREE.Mesh(new THREE.BoxGeometry(...size), material);
      mesh.position.set(...at);
      this.group.add(mesh);
      return mesh;
    };
    const body = paint(0xe2673f);
    add([1.9, 0.55, 4], [0, 0.72, 0], body);
    add([1.6, 0.55, 1.9], [0, 1.25, 0.25], paint(0x2a3038));
    add([1.62, 0.08, 1.7], [0, 1.55, 0.25], body);
    const back = paint(0xaa1a12, 0x701008);
    for (const side of [-0.7, 0.7]) add([0.35, 0.16, 0.05], [side, 0.82, 2.02], back);
    const tire = new THREE.CylinderGeometry(0.4, 0.4, 0.32, 12).rotateZ(Math.PI / 2);
    for (const [x, z] of [[-0.95, -1.25], [0.95, -1.25], [-0.95, 1.3], [0.95, 1.3]] as const) {
      const wheel = new THREE.Mesh(tire, paint(0x1c1c1e));
      wheel.position.set(x, 0.4, z);
      this.wheels.push(wheel);
      this.group.add(wheel);
    }
    const shade = new THREE.Mesh(
      new THREE.PlaneGeometry(2.5, 4.7).rotateX(-Math.PI / 2),
      new THREE.MeshBasicMaterial({ color: 0, transparent: true, opacity: 0.35, depthWrite: false }),
    );
    shade.position.y = 0.05;
    this.group.add(shade);

    this.glow = new THREE.MeshBasicMaterial({ color: 0x7fe3ff, transparent: true, opacity: 0, vertexColors: true, depthWrite: false, blending: THREE.AdditiveBlending });
    for (const side of [-0.72, 0.72]) {
      const trail = new THREE.PlaneGeometry(0.34, 6).rotateX(-Math.PI / 2);
      // Bright at the car and gone at its end.
      const fade = new Float32Array([1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0, 0]);
      trail.setAttribute("color", new THREE.BufferAttribute(fade, 3));
      const mesh = new THREE.Mesh(trail, this.glow);
      mesh.position.set(side, 0.5, 5);
      this.group.add(mesh);
    }
    const halo = new THREE.Mesh(new THREE.CircleGeometry(1.5, 24).rotateX(-Math.PI / 2), this.glow);
    const white = new Float32Array(halo.geometry.getAttribute("position").count * 3);
    white.fill(0.45, 0, 3);
    halo.geometry.setAttribute("color", new THREE.BufferAttribute(white, 3));
    halo.scale.set(1.2, 1, 2);
    halo.position.y = 0.08;
    this.group.add(halo);

    this.lamps.position.set(0, 1.2, -1.8);
    this.lamps.target.position.set(0, -0.5, -25);
    this.group.add(this.lamps, this.lamps.target);
  }

  setLamps(on: boolean) {
    this.lamps.intensity = on ? 60 : 0;
  }

  update(seconds: number, speed: number, onTarget: boolean) {
    for (const wheel of this.wheels) wheel.rotation.x -= (speed * seconds) / 0.4;
    const step = seconds / config.motion.glowSeconds;
    this.glowing = Math.min(1, Math.max(0, this.glowing + (onTarget ? step : -step)));
    this.glow.opacity = this.glowing * 0.85;
  }
}
