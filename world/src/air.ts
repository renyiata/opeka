import * as THREE from "three";
import type { ThemeName } from "./messages.ts";

/** What the air does to the light, the same for everything that is drawn. Zero everywhere means plain fog and no change of colors. */
export interface Air {
  /** Where fog begins and where nothing is seen any more. */
  reach: { value: THREE.Vector2 };
  /** The warm light that haze has towards the sun. */
  hazeSun: { value: THREE.Color };
  hazeToSun: { value: THREE.Vector3 };
  /** How thick it is near the ground, and how many meters up it gets thin. */
  hazeLow: { value: THREE.Vector2 };
  /** The colors of a world: more of red, green and blue, and how much more color and contrast. */
  gradeTint: { value: THREE.Color };
  gradeMore: { value: THREE.Vector2 };
}
export const newAir = (): Air => ({
  reach: { value: new THREE.Vector2(100, 400) }, hazeSun: { value: new THREE.Color(0) }, hazeToSun: { value: new THREE.Vector3(0, 1, 0) },
  hazeLow: { value: new THREE.Vector2(0, 8) }, gradeTint: { value: new THREE.Color(0) }, gradeMore: { value: new THREE.Vector2() },
});

/** Small steps: it is still the same world. */
export const GRADES: Record<ThemeName, { tint: readonly [number, number, number]; color: number; contrast: number }> = {
  mountain: { tint: [-0.01, 0.005, 0.03], color: 0.08, contrast: 0.05 },
  coast: { tint: [0.05, 0.01, -0.02], color: 0.1, contrast: 0.04 },
  forest: { tint: [0.015, 0.02, -0.03], color: 0.06, contrast: 0.06 },
  kart: { tint: [0.02, 0.005, 0.01], color: 0.12, contrast: 0.03 },
  platformer: { tint: [0.03, 0.015, -0.02], color: 0.1, contrast: 0.03 },
  neon: { tint: [0.02, -0.02, 0.05], color: 0.15, contrast: 0.08 },
  city: { tint: [0.01, 0, 0.015], color: 0.05, contrast: 0.06 },
  plains: { tint: [0.045, 0.02, -0.04], color: 0.08, contrast: 0.04 },
};

/** How bright the haze is towards the sun: `near` is 1 there. The sky uses the same, or the ground would not fade into it. */
export const GLOW = "float glowOf(float near) { float n = near * near; float n4 = n * n; return n4 * n4 * near; }";

/** From which part of the view on things fade in. */
export const FADE_FROM = 0.68;

const { ShaderChunk } = THREE;
const swap = (name: keyof typeof ShaderChunk, from: string, to: string) => {
  if (!ShaderChunk[name].includes(from)) throw new Error(`three.js has changed: ${name}`);
  ShaderChunk[name] = ShaderChunk[name].replace(from, to);
};
// The shaders of three.js are put together from these parts, so all materials get the same haze and colors.
ShaderChunk.fog_pars_vertex = "#ifdef USE_FOG\n varying vec3 vHaze;\n#endif";
// From the camera, but turned as the world is.
ShaderChunk.fog_vertex = "#ifdef USE_FOG\n vHaze = mvPosition.xyz * mat3(viewMatrix);\n#endif";
ShaderChunk.fog_pars_fragment = `#ifdef USE_FOG
  uniform vec3 fogColor; uniform float fogNear; uniform float fogFar; uniform vec3 hazeSun; uniform vec3 hazeToSun; uniform vec2 hazeLow; varying vec3 vHaze;
  ${GLOW}
#endif`;
ShaderChunk.fog_fragment = `#ifdef USE_FOG
  float hazeAway = length(vHaze);
  float hazeUp = max(cameraPosition.y + vHaze.y + 2.0, 0.0);
  float hazeThick = 1.0 - (1.0 - smoothstep(fogNear, fogFar, hazeAway)) * (1.0 - hazeLow.x * exp(-hazeUp / max(hazeLow.y, 1.0)) * smoothstep(12.0, fogFar * 0.75, hazeAway));
  gl_FragColor.rgb = mix(gl_FragColor.rgb, fogColor + hazeSun * glowOf(max(dot(vHaze, hazeToSun) / max(hazeAway, 0.001), 0.0)), hazeThick);
  // The last part of the view fades in over what is behind it, which often has another color than the haze.
  #if defined(ALPHA_TO_COVERAGE) || !defined(OPAQUE)
    float hazeShown = 1.0 - smoothstep(fogFar * ${FADE_FROM}, fogFar * 0.98, hazeAway);
    #ifdef ALPHA_TO_COVERAGE
      // Between the few steps that there are, the dots take turns.
      hazeShown = clamp(hazeShown + 0.25 * (fract(52.9829 * fract(dot(gl_FragCoord.xy, vec2(0.06711, 0.00584)))) - 0.5) * step(0.004, hazeShown), 0.0, 1.0);
    #endif
    gl_FragColor.a *= hazeShown;
  #endif
#endif`;
ShaderChunk.tonemapping_pars_fragment += `
  uniform vec3 gradeTint; uniform vec2 gradeMore;
  vec3 graded(vec3 color) {
    color *= 1.0 + gradeTint;
    color = mix(vec3(dot(color, vec3(0.2126, 0.7152, 0.0722))), color, 1.0 + gradeMore.x);
    return max(mix(vec3(0.2), color, 1.0 + gradeMore.y), 0.0);
  }`;
swap("tonemapping_fragment", "toneMapping( gl_FragColor.rgb )", "toneMapping( graded( gl_FragColor.rgb ) )");
// Shadows end softly at the edge of their square, and cost nothing outside it.
const EDGE = "vec2 inside = min( shadowCoord.xy, 1.0 - shadowCoord.xy );\n shadowIntensity *= smoothstep( 0.0, 0.24, min( inside.x, inside.y ) );\n bool frustumTest = inFrustum && shadowIntensity > 0.0 && shadowCoord.z <= 1.0;";
swap("shadowmap_pars_fragment", "bool frustumTest = inFrustum && shadowCoord.z <= 1.0;", EDGE);

/** Gives a material of three.js the numbers of the air. Its own changes stay. */
export function inAir<M extends THREE.Material>(material: M, air: Air): M {
  const own = material.onBeforeCompile;
  const key = material.customProgramCacheKey();
  material.onBeforeCompile = function (shader, renderer) {
    own.call(this, shader, renderer);
    const { hazeSun, hazeToSun, hazeLow, gradeTint, gradeMore } = air;
    Object.assign(shader.uniforms, { hazeSun, hazeToSun, hazeLow, gradeTint, gradeMore });
  };
  material.customProgramCacheKey = () => key;
  return material;
}
