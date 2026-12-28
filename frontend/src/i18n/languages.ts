import type { i18n as I18n } from 'i18next';

const STORAGE_KEY = 'openregistry.lang';

/** Never caches: the fallback `en` would then look like a choice of the user. */
export const LANGUAGE_DETECTION = {
  order: ['localStorage', 'navigator'],
  caches: [] as string[],
  lookupLocalStorage: STORAGE_KEY,
};

/** In the catalog but not offered. The checks still cover their texts, so they can come back. */
export const HIDDEN_LANGUAGES: readonly string[] = ['ar'];

/** Never empty, because the catalog must list `en`. */
export function visibleLanguages(
  languages: readonly string[],
  hidden: readonly string[] = HIDDEN_LANGUAGES,
): string[] {
  const visible = languages.filter((l) => !hidden.includes(l));
  return visible.length > 0 ? visible : [...languages];
}

let offered: readonly string[] = ['en'];

/** Default first. */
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

/** Lasts only for this visit when storage is blocked. */
export function rememberLanguage(lang: string): void {
  try {
    localStorage.setItem(STORAGE_KEY, lang);
  } catch {
    // Storage is blocked.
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
 * A remembered language that is offered wins, a remembered one that is not gives the default.
 * Otherwise the first offered browser language, else the default.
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
