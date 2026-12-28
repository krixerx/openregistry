import i18n from 'i18next';
import LanguageDetector from 'i18next-browser-languagedetector';
import { initReactI18next } from 'react-i18next';
import { CORE_LANGUAGES } from '../pack/catalog';
import { LANGUAGE_DETECTION, applyDocumentDirection } from './languages';

/**
 * The core texts: the name of each file is its namespace, `common` the default. Service texts are
 * added by pack/catalog.ts.
 */
const files = import.meta.glob('./locales/*/*.json', { eager: true }) as Record<
  string,
  { default: Record<string, unknown> }
>;

const resources: Record<string, Record<string, Record<string, unknown>>> = {};
for (const [path, mod] of Object.entries(files)) {
  const m = path.match(/\.\/locales\/([^/]+)\/([^/]+)\.json$/);
  if (!m) continue;
  const [, lang, ns] = m;
  (resources[lang] ??= {})[ns] = mod.default;
}

export type SupportedLang = (typeof CORE_LANGUAGES)[number];

i18n
  .use(LanguageDetector)
  .use(initReactI18next)
  .init({
    resources,
    fallbackLng: 'en',
    supportedLngs: [...CORE_LANGUAGES],
    nonExplicitSupportedLngs: true,
    defaultNS: 'common',
    interpolation: { escapeValue: false },
    detection: LANGUAGE_DETECTION,
  });

applyDocumentDirection(i18n.resolvedLanguage ?? 'en');
i18n.on('languageChanged', () => applyDocumentDirection(i18n.resolvedLanguage ?? 'en'));

export default i18n;
