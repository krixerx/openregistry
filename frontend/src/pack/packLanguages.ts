import { existsSync, readFileSync } from 'node:fs';
import { resolve } from 'node:path';

/** For a catalog without `languages`. */
export const DEFAULT_PACK_LANGUAGES = ['en', 'ar'];

/** Null when catalog.json has none. */
export function declaredLanguages(contentDir: string): string[] | null {
  const file = resolve(contentDir, 'catalog.json');
  if (!existsSync(file)) return null;
  const languages = JSON.parse(readFileSync(file, 'utf-8')).languages;
  return Array.isArray(languages) ? languages.map(String) : null;
}

/** What every check of texts runs over. */
export function packLanguages(contentDir: string): string[] {
  return declaredLanguages(contentDir) ?? DEFAULT_PACK_LANGUAGES;
}
