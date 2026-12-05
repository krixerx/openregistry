import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join, relative } from 'node:path';
import { describe, expect, it } from 'vitest';

const SRC = __dirname;

function sourceFiles(dir: string): string[] {
  return readdirSync(dir).flatMap((name) => {
    const path = join(dir, name);
    if (statSync(path).isDirectory()) return sourceFiles(path);
    return /\.(ts|tsx)$/.test(name) && !/\.test\.(ts|tsx)$/.test(name) ? [path] : [];
  });
}

describe('engine history', () => {
  it('is not read by the SPA: no non-test source mentions /history/', () => {
    const offenders = sourceFiles(SRC)
      .filter((f) => readFileSync(f, 'utf8').includes('/history/'))
      .map((f) => relative(SRC, f));
    expect(offenders).toEqual([]);
  });
});
