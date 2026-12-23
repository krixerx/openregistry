import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { describe, expect, it } from 'vitest';
import { rosettePaths, type RosetteDetail } from './rosettePaths';

interface Vector {
  seed: string;
  detail: RosetteDetail;
  rings: string[];
}

/** The engine's Java geometry reads the same file, so the paper and the page draw one rosette. */
const vectors = JSON.parse(
  readFileSync(resolve(__dirname, 'rosette-vectors.json'), 'utf-8'),
) as Vector[];

describe('rosette test data shared with the engine', () => {
  it('covers a UUID, a case number and two neighbouring case numbers', () => {
    expect(vectors.map((v) => v.seed)).toEqual([
      '3f2b8c1e-9a47-4d0b-bc55-6e1f0a7d2c94',
      'BR000001',
      'VR000417',
      'VR000418',
    ]);
  });

  it.each(vectors)('matches the geometry for $seed', ({ seed, detail, rings }) => {
    expect(rosettePaths(seed, detail)).toEqual(rings);
  });
});
