import * as THREE from "three";
import type { Air } from "./air.ts";

export interface SoftStrength {
  /** The strength of the contact shadows, 0 to 1. */
  shade: { value: number };
  /** The strength of the light around lamps. */
  shine: { value: number };
}
/** The kinds of soft patches. The last two are light. */
export const [ROUND, SQUARE, POOL, HALO] = [0, 1, 2, 3];

/**
 * One material for soft patches: contact shadows, light on the road and halos around lamps. Shadows only cover and
 * light only adds, so one draw call does both. There are no real lights (VIEW-14).
 */
export function softMaterial(air: Air, strength: SoftStrength, tide = { value: 0 }) {
  return new THREE.ShaderMaterial({
    transparent: true,
    depthWrite: false,
    side: THREE.DoubleSide,
    blending: THREE.CustomBlending,
    blendSrc: THREE.OneFactor,
    blendDst: THREE.OneMinusSrcAlphaFactor,
    polygonOffset: true,
    polygonOffsetFactor: -2,
    polygonOffsetUnits: -4,
    uniforms: { tide, reach: air.reach, shade: strength.shade, shine: strength.shine },
    vertexShader: `
      attribute vec4 patch_; attribute vec3 tint; attribute vec2 lift; uniform float tide; varying vec2 at; varying vec3 vTint; varying float vKind; varying float shown;
      uniform vec2 reach;
      void main() {
        vec4 eye = modelViewMatrix * vec4(position + vec3(0.0, lift.x * tide - lift.y, 0.0), 1.0);
        at = patch_.xy; vTint = tint; vKind = patch_.w;
        // Light around a lamp faces the camera, a little in front of the lamp.
        eye.xy += patch_.xy * patch_.z;
        eye.z += 0.4 * patch_.z;
        shown = 1.0 - smoothstep(reach.x, reach.y, length(eye.xyz));
        gl_Position = projectionMatrix * eye;
      }`,
    fragmentShader: `
      uniform float shade; uniform float shine; varying vec2 at; varying vec3 vTint; varying float vKind; varying float shown;
      void main() {
        float far = length(at);
        if (vKind < 1.5) {
          float dark = vKind < 0.5 ? 1.0 - smoothstep(0.1, 1.0, far) : 1.0 - smoothstep(0.0, 1.0, length(max(abs(at) - 0.55, 0.0)) / 0.45);
          gl_FragColor = vec4(0.0, 0.0, 0.0, dark * vTint.r * shade * shown);
        } else {
          float light = max(1.0 - far, 0.0);
          light = vKind < 2.5 ? light * light * (1.5 - 0.5 * light) : 0.45 * light * light + 0.55 * light * light * light * light * light;
          gl_FragColor = vec4(vTint * light * shine * shown, 0.0);
        }
      }`,
  });
}

/** Many soft patches in one draw call. The dark ones come first, so by day the light can be left out. */
export class Soft {
  readonly mesh: THREE.Mesh<THREE.BufferGeometry, THREE.ShaderMaterial>;
  private used = 0;
  private dark = 0;
  private readonly most: number;

  constructor(material: THREE.ShaderMaterial, most: number) {
    this.most = most;
    const index = new Uint16Array(most * 6);
    for (let i = 0; i < most; i++) index.set([0, 1, 2, 1, 3, 2].map((k) => i * 4 + k), i * 6);
    const shape = new THREE.BufferGeometry()
      .setAttribute("position", new THREE.BufferAttribute(new Float32Array(most * 12), 3))
      .setAttribute("patch_", new THREE.BufferAttribute(new Float32Array(most * 16), 4))
      .setAttribute("lift", new THREE.BufferAttribute(new Float32Array(most * 8), 2))
      .setAttribute("tint", new THREE.BufferAttribute(new Float32Array(most * 12), 3))
      .setIndex(new THREE.BufferAttribute(index, 1));
    this.mesh = new THREE.Mesh(shape, material);
    this.mesh.frustumCulled = false;
    this.mesh.renderOrder = 2;
  }

  begin() {
    this.used = this.dark = 0;
  }

  /**
   * `corners` are four places: -u -v, +u -v, -u +v, +u +v. `uv` is the range of the patch that is drawn. `lifts` are
   * two numbers for each vertex: see LIFT in surface.ts.
   */
  flat(kind: number, corners: readonly number[], uv: readonly [number, number, number, number], r: number, g: number, b: number, lifts?: readonly number[]) {
    if (this.used >= this.most) return;
    const { position, patch_, tint, lift } = this.mesh.geometry.attributes as Record<string, THREE.BufferAttribute>;
    const first = this.used++ * 4;
    for (let k = 0; k < 4; k++) {
      position!.setXYZ(first + k, corners[k * 3]!, corners[k * 3 + 1]!, corners[k * 3 + 2]!);
      patch_!.setXYZW(first + k, uv[k % 2]!, uv[2 + (k >> 1)]!, 0, kind);
      tint!.setXYZ(first + k, r, g, b);
      lift!.setXY(first + k, lifts?.[k * 2] ?? 0, lifts?.[k * 2 + 1] ?? 0);
    }
    if (kind < POOL!) this.dark = this.used;
  }

  halo(x: number, y: number, z: number, size: number, r: number, g: number, b: number, lift: readonly [number, number] = [0, 0]) {
    this.flat(HALO!, [x, y, z, x, y, z, x, y, z, x, y, z], [-1, 1, -1, 1], r, g, b, [...lift, ...lift, ...lift, ...lift]);
    const patch = this.mesh.geometry.attributes.patch_ as THREE.BufferAttribute;
    for (let k = 1; k <= 4; k++) patch.setZ(this.used * 4 - k, size);
  }

  end() {
    (this.mesh.geometry.attributes.position as THREE.BufferAttribute).array.fill(0, this.used * 12);
    for (const one of Object.values(this.mesh.geometry.attributes)) (one as THREE.BufferAttribute).needsUpdate = true;
  }

  show(hasShade: boolean, hasLight: boolean) {
    const from = hasShade ? 0 : this.dark;
    const to = hasLight ? this.used : this.dark;
    this.mesh.geometry.setDrawRange(from * 6, (to - from) * 6);
    this.mesh.visible = to > from;
  }
}
