import { readFileSync, readdirSync, statSync } from 'node:fs';
import { relative, resolve, sep } from 'node:path';
import { describe, expect, it } from 'vitest';

const SRC = resolve(__dirname, '..');

function sources(dir: string): string[] {
  return readdirSync(dir).flatMap((name) => {
    const path = resolve(dir, name);
    if (statSync(path).isDirectory()) return sources(path);
    return /\.tsx$/.test(name) && !/\.test\./.test(name) ? [path] : [];
  });
}

describe('pages never render the server message (F7)', () => {
  it('has no component reading an error message or serverMessage', () => {
    const offenders: string[] = [];
    for (const file of sources(SRC)) {
      const rel = relative(SRC, file).split(sep).join('/');
      const text = readFileSync(file, 'utf-8');
      if (/\bserverMessage\b|\b(e|err|error|cause)\.message\b|String\((e|err|error)\)/.test(text))
        offenders.push(rel);
    }
    expect(offenders).toEqual([]);
  });
});
