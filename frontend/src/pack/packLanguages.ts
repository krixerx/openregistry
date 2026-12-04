import { existsSync, readFileSync } from 'node:fs';
import { resolve } from 'node:path';

/** What a catalog without `languages` offers. */
export const DEFAULT_PACK_LANGUAGES = ['en', 'ar'];

/** The `languages` of `<contentDir>/catalog.json`, or `null` when it declares none. */
export function declaredLanguages(contentDir: string): string[] | null {
  const file = resolve(contentDir, 'catalog.json');
  if (!existsSync(file)) return null;
  const languages = JSON.parse(readFileSync(file, 'utf-8')).languages;
  return Array.isArray(languages) ? languages.map(String) : null;
}

/** The languages every text check runs over: the declared ones, else `[en, ar]`. */
export function packLanguages(contentDir: string): string[] {
  return declaredLanguages(contentDir) ?? DEFAULT_PACK_LANGUAGES;
}
