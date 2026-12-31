/**
 * Bakes ambient occlusion and window indices into vertex attributes. Shapes are triangle lists with three vertices per
 * triangle and three numbers per vertex. Used by tools/make-models.ts, and by plants.ts for the shapes made in code.
 */
type Numbers = ArrayLike<number>;

const key = (list: Numbers, corner: number, digits: number) => `${list[corner * 3]!.toFixed(digits)},${list[corner * 3 + 1]!.toFixed(digits)},${list[corner * 3 + 2]!.toFixed(digits)}`;

/** The ambient occlusion of each vertex, 0 to 1. Only surfaces within `reach` count. */
export function occlusion(positions: Numbers, normals: Numbers, reach: number, rays: number): Float32Array {
  const corners = positions.length / 3;
  const out = new Float32Array(corners);
  const triangles = corners / 3;
  const boxes = new Float32Array(triangles * 6);
  for (let t = 0; t < triangles; t++) {
    for (let k = 0; k < 3; k++) {
      const [a, b, c] = [positions[t * 9 + k]!, positions[t * 9 + 3 + k]!, positions[t * 9 + 6 + k]!];
      boxes[t * 6 + k] = Math.min(a, b, c);
      boxes[t * 6 + 3 + k] = Math.max(a, b, c);
    }
  }
  const faces = facesOf(positions);
  const seen = new Map<string, number>();
  const near = new Int32Array(triangles);
  for (let corner = 0; corner < corners; corner++) {
    const id = `${key(positions, corner, 2)}|${key(normals, corner, 1)}`;
    const known = seen.get(id);
    if (known !== undefined) {
      out[corner] = known;
      continue;
    }
    const [nx, ny, nz] = [normals[corner * 3]!, normals[corner * 3 + 1]!, normals[corner * 3 + 2]!];
    // Moves the sample a little toward the center of its triangle, or a vertex on an edge would only see its own faces.
    const first = corner - (corner % 3);
    const from = [0, 1, 2].map((k) => {
      const middle = (positions[first * 3 + k]! + positions[first * 3 + 3 + k]! + positions[first * 3 + 6 + k]!) / 3;
      return positions[corner * 3 + k]! * 0.96 + middle * 0.04 + [nx, ny, nz][k]! * 0.02;
    }) as [number, number, number];
    let many = 0;
    for (let t = 0; t < triangles; t++) {
      let isNear = true;
      for (let k = 0; k < 3 && isNear; k++) isNear = boxes[t * 6 + k]! < from[k]! + reach && boxes[t * 6 + 3 + k]! > from[k]! - reach;
      if (isNear) near[many++] = t;
    }
    // Two tangent directions of the surface.
    const [ux, uy, uz] = Math.abs(ny) < 0.9 ? unit(nz, 0, -nx) : unit(0, -nz, ny);
    const [vx, vy, vz] = [ny * uz - nz * uy, nz * ux - nx * uz, nx * uy - ny * ux];
    let shut = 0;
    for (let ray = 0; ray < rays; ray++) {
      const part = (ray + 0.5) / rays;
      const [flat, up, angle] = [Math.sqrt(part), Math.sqrt(1 - part), ray * 2.399963];
      const [a, b] = [flat * Math.cos(angle), flat * Math.sin(angle)];
      const hit = nearest(faces, near, many, from[0], from[1], from[2], a * ux + b * vx + up * nx, a * uy + b * vy + up * ny, a * uz + b * vz + up * nz, reach);
      shut += 1 - hit / reach;
    }
    out[corner] = Math.min(1, shut / rays);
    seen.set(id, out[corner]!);
  }
  return out;
}

const unit = (x: number, y: number, z: number) => {
  const long = Math.hypot(x, y, z) || 1;
  return [x / long, y / long, z / long] as const;
};

/** For each triangle: its first vertex, two edges, and its bounding sphere. */
const FACE = 13;
function facesOf(positions: Numbers): Float64Array {
  const out = new Float64Array((positions.length / 9) * FACE);
  for (let t = 0; t < positions.length / 9; t++) {
    let square = 0;
    for (let k = 0; k < 3; k++) {
      const [a, b, c] = [positions[t * 9 + k]!, positions[t * 9 + 3 + k]!, positions[t * 9 + 6 + k]!];
      const middle = (Math.min(a, b, c) + Math.max(a, b, c)) / 2;
      out[t * FACE + k] = a;
      out[t * FACE + 3 + k] = b - a;
      out[t * FACE + 6 + k] = c - a;
      out[t * FACE + 9 + k] = middle;
      square += (Math.max(a, b, c) - middle) ** 2;
    }
    out[t * FACE + 12] = square;
  }
  return out;
}

function nearest(f: Float64Array, triangles: Int32Array, many: number, ox: number, oy: number, oz: number, dx: number, dy: number, dz: number, reach: number) {
  let best = reach;
  for (let i = 0; i < many; i++) {
    const at = triangles[i]! * FACE;
    // The distance of the ray from the bounding sphere.
    const mx = f[at + 9]! - ox, my = f[at + 10]! - oy, mz = f[at + 11]! - oz;
    const ahead = mx * dx + my * dy + mz * dz;
    if (mx * mx + my * my + mz * mz - ahead * ahead > f[at + 12]!) continue;
    const e1x = f[at + 3]!, e1y = f[at + 4]!, e1z = f[at + 5]!, e2x = f[at + 6]!, e2y = f[at + 7]!, e2z = f[at + 8]!;
    const px = dy * e2z - dz * e2y, py = dz * e2x - dx * e2z, pz = dx * e2y - dy * e2x;
    const det = e1x * px + e1y * py + e1z * pz;
    if (det < 1e-9 && det > -1e-9) continue;
    const sx = ox - f[at]!, sy = oy - f[at + 1]!, sz = oz - f[at + 2]!;
    const u = (sx * px + sy * py + sz * pz) / det;
    if (u < 0 || u > 1) continue;
    const qx = sy * e1z - sz * e1y, qy = sz * e1x - sx * e1z, qz = sx * e1y - sy * e1x;
    const v = (dx * qx + dy * qy + dz * qz) / det;
    if (v < 0 || u + v > 1) continue;
    const far = (e2x * qx + e2y * qy + e2z * qz) / det;
    if (far > 0.001 && far < best) best = far;
  }
  return best;
}

/** Triangles that share a vertex get the same number. -1 for those that `takes` leaves out. */
export function islands(positions: Numbers, takes: (triangle: number) => boolean, apart: (triangle: number) => string = () => ""): Int32Array {
  const triangles = positions.length / 9;
  const parent = Int32Array.from({ length: triangles }, (_, t) => t);
  const root = (t: number): number => {
    while (parent[t] !== t) t = parent[t] = parent[parent[t]!]!;
    return t;
  };
  const owners = new Map<string, number>();
  for (let t = 0; t < triangles; t++) {
    if (!takes(t)) continue;
    for (let k = 0; k < 3; k++) {
      const id = `${key(positions, t * 3 + k, 2)}|${apart(t)}`;
      const owner = owners.get(id);
      if (owner === undefined) owners.set(id, t);
      else parent[root(t)] = root(owner);
    }
  }
  const numbers = new Map<number, number>();
  return Int32Array.from({ length: triangles }, (_, t) => {
    if (!takes(t)) return -1;
    const top = root(t);
    if (!numbers.has(top)) numbers.set(top, numbers.size);
    return numbers.get(top)!;
  });
}

/** The approximate size of a drawn window, with the wall around it, in meters. */
export const WINDOW_M = [2.3, 3.3] as const;
/** The number of steps per column that fits in a byte. A wall therefore has at most 31 columns and rows. */
export const PARTS = 8;

/**
 * For each vertex of a wall: how many columns and rows of windows come before it. Every wall has a whole number of
 * them, so no window is cut at an edge.
 */
export function windowsOf(positions: Numbers, isWall: (triangle: number) => boolean): Float32Array {
  // Uses the normals of the flat faces. Vertex normals may be smoothed, and then two halves of a wall would count their
  // columns differently.
  const normals = new Float32Array(positions.length);
  for (let t = 0; t < positions.length; t += 9) {
    const [a, b] = [[0, 1, 2].map((k) => positions[t + 3 + k]! - positions[t + k]!), [0, 1, 2].map((k) => positions[t + 6 + k]! - positions[t + k]!)] as [number[], number[]];
    const n = unit(a[1]! * b[2]! - a[2]! * b[1]!, a[2]! * b[0]! - a[0]! * b[2]!, a[0]! * b[1]! - a[1]! * b[0]!);
    for (let k = 0; k < 9; k++) normals[t + k] = n[k % 3]!;
  }
  const out = new Float32Array((positions.length / 3) * 2);
  const facing = (t: number) => key(normals, t * 3, 1);
  const walls = islands(positions, isWall, facing);
  const along = (corner: number) => {
    const first = corner - (corner % 3);
    // The same for all vertices of a face: to the right for someone who looks at the wall.
    return positions[corner * 3]! * normals[first * 3 + 2]! - positions[corner * 3 + 2]! * normals[first * 3]!;
  };
  const ends = new Map<number, [number, number, number, number]>();
  const each = (use: (corner: number, wall: number) => void) => walls.forEach((wall, t) => { if (wall >= 0) for (let k = 0; k < 3; k++) use(t * 3 + k, wall); });
  each((corner, wall) => {
    const [a, y] = [along(corner), positions[corner * 3 + 1]!];
    const end = ends.get(wall) ?? [Infinity, -Infinity, Infinity, -Infinity];
    ends.set(wall, [Math.min(end[0], a), Math.max(end[1], a), Math.min(end[2], y), Math.max(end[3], y)]);
  });
  const most = Math.floor(255 / PARTS);
  each((corner, wall) => {
    const [left, right, low, high] = ends.get(wall)!;
    const cells = (value: number, from: number, to: number, size: number) =>
      ((value - from) / Math.max(0.001, to - from)) * Math.min(most, Math.max(1, Math.round((to - from) / size)));
    out[corner * 2] = cells(along(corner), left, right, WINDOW_M[0]);
    out[corner * 2 + 1] = cells(positions[corner * 3 + 1]!, low, high, WINDOW_M[1]);
  });
  return out;
}
