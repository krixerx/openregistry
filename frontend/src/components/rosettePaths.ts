/** Geometry of a rosette: the line pattern of its rings, derived from the seed alone. */

/** Rings in every rosette; further steps add none. */
export const RINGS = 4;

/** Radius of the disc behind the rings, in the units of a view box from -100 to 100. */
export const DISC_RADIUS = 99;

/** Radius of the free middle that holds the icon. */
export const CENTRE_RADIUS = 27;

const FIRST_RADIUS = 86;
const RING_STEP = 16;
const WAVE = 9.5;
const BITS_PER_RING = 6;
const FIRST_RING_SHAPES = 2 ** BITS_PER_RING;

/** `coarse` has fewer strands and points, for small sizes and long lists. */
export type RosetteDetail = 'coarse' | 'fine';

const STRANDS: Record<RosetteDetail, number> = { coarse: 3, fine: 9 };
const POINTS_PER_LOBE: Record<RosetteDetail, number> = { coarse: 8, fine: 14 };

/**
 * 30 bits, six per ring, for looks only and not for security. The first ring's bits are a
 * polynomial hash, which never gives two consecutive case numbers the same value; FNV-1a
 * spreads the rest.
 */
function shapeBits(seed: string): number {
  let fnv = 0x811c9dc5;
  let polynomial = 0;
  for (let i = 0; i < seed.length; i++) {
    const code = seed.charCodeAt(i);
    fnv = Math.imul(fnv ^ code, 0x01000193);
    polynomial = (polynomial * 31 + code) % FIRST_RING_SHAPES;
  }
  return ((fnv & ~(FIRST_RING_SHAPES - 1)) | polynomial) >>> 0;
}

/** One SVG path per ring, outermost first, each made of several closed waves. */
export function rosettePaths(seed: string, detail: RosetteDetail): string[] {
  const shape = shapeBits(seed);
  const strands = STRANDS[detail];
  return Array.from({ length: RINGS }, (_, ring) => {
    const bits = shape >>> (ring * BITS_PER_RING);
    const lobes = 14 - ring * 2 + (bits & 7);
    const pinches = (bits >>> 3) & 3;
    const turn = ((bits >>> 5) & 1) * (Math.PI / 4);
    const radius = FIRST_RADIUS - ring * RING_STEP;
    const points = lobes * POINTS_PER_LOBE[detail];
    let path = '';
    for (let strand = 0; strand < strands; strand++) {
      const phase = (strand * 2 * Math.PI) / strands;
      for (let i = 0; i < points; i++) {
        const angle = (i / points) * 2 * Math.PI;
        const r =
          radius + WAVE * Math.sin(lobes * angle + phase) * Math.cos(pinches * angle + turn);
        path += `${i ? 'L' : 'M'}${(r * Math.cos(angle)).toFixed(1)} ${(r * Math.sin(angle)).toFixed(1)}`;
      }
      path += 'Z';
    }
    return path;
  });
}
