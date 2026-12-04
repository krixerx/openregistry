import type { i18n as I18n } from 'i18next';

const STORAGE_KEY = 'openregistry.lang';

/**
 * Detector options. It never caches: i18next would remember its best match,
 * the fallback `en` for a browser with no core language, and that is not a
 * choice. Only `applyPackLanguages` and the switcher write the key.
 */
export const LANGUAGE_DETECTION = {
  order: ['localStorage', 'navigator'],
  caches: [] as string[],
  lookupLocalStorage: STORAGE_KEY,
};

/**
 * Pack languages the portal does not offer although the pack ships their texts.
 * The pack checks still run over them, so taking one out of this list brings it back.
 */
export const HIDDEN_LANGUAGES: readonly string[] = ['ar'];

/** The pack's languages without the hidden ones; never empty, since a pack always declares `en`. */
export function visibleLanguages(
  languages: readonly string[],
  hidden: readonly string[] = HIDDEN_LANGUAGES,
): string[] {
  const visible = languages.filter((l) => !hidden.includes(l));
  return visible.length > 0 ? visible : [...languages];
}

let offered: readonly string[] = ['en'];

/** The languages the pack offers, default first. */
export function offeredLanguages(): readonly string[] {
  return offered;
}

export function isRtl(lang: string): boolean {
  return lang === 'ar';
}

export function applyDocumentDirection(lang: string): void {
  if (typeof document === 'undefined') return;
  document.documentElement.lang = lang;
  document.documentElement.dir = isRtl(lang) ? 'rtl' : 'ltr';
}

function offeredBase(tag: string, languages: readonly string[]): string | undefined {
  const base = tag.toLowerCase().split('-')[0];
  return languages.find((l) => l === base);
}

/** Remembers the language the user is on; storage may be blocked, then it lasts for this visit only. */
export function rememberLanguage(lang: string): void {
  try {
    localStorage.setItem(STORAGE_KEY, lang);
  } catch {
    // Not remembered.
  }
}

function storedLanguage(): string | null {
  try {
    return localStorage.getItem(STORAGE_KEY);
  } catch {
    return null;
  }
}

/**
 * Restricts the portal to the pack's languages. A remembered language the pack
 * offers wins; one it does not offer gives way to the pack's default (the first
 * entry), not to the browser. With nothing remembered, the first offered
 * browser language, else the default. It reads storage and the browser
 * directly because i18next has already resolved an unsupported browser
 * language to its fallback `en`, which a pack declaring `[es, en]` must not
 * mistake for a choice. The result is remembered and applied to
 * `<html lang dir>`.
 */
export async function applyPackLanguages(
  i18n: I18n,
  languages: readonly string[],
  browserLanguages: readonly string[] = navigator.languages ?? [],
): Promise<string> {
  offered = languages;
  const stored = storedLanguage();
  const fromBrowser = () =>
    browserLanguages.map((l) => offeredBase(l, languages)).find((l) => l !== undefined);
  const chosen = stored
    ? (offeredBase(stored, languages) ?? languages[0])
    : (fromBrowser() ?? languages[0]);
  await i18n.changeLanguage(chosen);
  rememberLanguage(chosen);
  applyDocumentDirection(chosen);
  return chosen;
}
