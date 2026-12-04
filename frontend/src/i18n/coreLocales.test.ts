import { readFileSync, readdirSync } from 'node:fs';
import { resolve } from 'node:path';
import { describe, expect, it } from 'vitest';

const LOCALES = resolve(__dirname, 'locales');
const LANGS = ['en', 'ar', 'es'];
const PLURAL = /_(zero|one|two|few|many|other)$/;

function leafKeys(value: unknown, prefix = ''): string[] {
  if (typeof value !== 'object' || value === null) return [prefix];
  return Object.entries(value).flatMap(([k, v]) => leafKeys(v, prefix ? `${prefix}.${k}` : k));
}

/** Plural forms differ per language, so a plural family counts as its base key. */
function baseKeys(lang: string, ns: string): Set<string> {
  const file = JSON.parse(readFileSync(resolve(LOCALES, lang, `${ns}.json`), 'utf-8'));
  return new Set(leafKeys(file).map((k) => k.replace(PLURAL, '')));
}

const namespaces = readdirSync(resolve(LOCALES, 'en'))
  .filter((f) => f.endsWith('.json'))
  .map((f) => f.replace(/\.json$/, ''));

describe('core locales', () => {
  it.each(LANGS)('%s has exactly the core namespaces', (lang) => {
    const files = readdirSync(resolve(LOCALES, lang))
      .filter((f) => f.endsWith('.json'))
      .map((f) => f.replace(/\.json$/, ''));
    expect(files.sort()).toEqual([...namespaces].sort());
  });

  it('has every key in every language', () => {
    const problems: string[] = [];
    for (const ns of namespaces) {
      const reference = baseKeys('en', ns);
      for (const lang of LANGS.filter((l) => l !== 'en')) {
        const keys = baseKeys(lang, ns);
        for (const key of reference)
          if (!keys.has(key)) problems.push(`${lang}/${ns}.json lacks ${key}`);
        for (const key of keys)
          if (!reference.has(key)) problems.push(`${lang}/${ns}.json has extra ${key}`);
      }
    }
    expect(problems).toEqual([]);
  });

  it('gives Spanish the _many form wherever it has plurals', () => {
    const problems: string[] = [];
    for (const ns of namespaces) {
      const file = JSON.parse(readFileSync(resolve(LOCALES, 'es', `${ns}.json`), 'utf-8'));
      const keys = new Set(leafKeys(file));
      for (const key of keys)
        if (key.endsWith('_one') && !keys.has(key.replace(/_one$/, '_many')))
          problems.push(`es/${ns}.json lacks ${key.replace(/_one$/, '_many')}`);
    }
    expect(problems).toEqual([]);
  });
});
