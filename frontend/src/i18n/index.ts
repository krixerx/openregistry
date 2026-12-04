import i18n from 'i18next';
import LanguageDetector from 'i18next-browser-languagedetector';
import { initReactI18next } from 'react-i18next';
import { CORE_LANGUAGES } from '../pack/catalog';
import { LANGUAGE_DETECTION, applyDocumentDirection } from './languages';

/**
 * Resources are assembled from ./locales/<lang>/<namespace>.json, so adding
 * a translated screen = dropping one JSON file per core language (en, ar, es) into locales/.
 * The file name becomes the i18next namespace; components opt in with
 * `useTranslation('<namespace>')`. `common` (app shell, shared actions,
 * categories) is the default namespace. These are the core's texts only:
 * service texts (form texts, the catalog, BPMN display names) come from the
 * service pack, added by pack/catalog.ts before the first render.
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
