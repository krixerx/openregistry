import type { TFunction } from 'i18next';

/**
 * The engine only has English names, so the `names` texts translate them. Unknown ones stay as they
 * are. The name itself is the key, so dots and colons must not split it.
 */
export function translateBackendName(t: TFunction, name: string | null | undefined): string {
  if (!name) return '';
  return t(name, { ns: 'names', keySeparator: false, nsSeparator: false, defaultValue: name });
}
