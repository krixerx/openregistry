import type { i18n as I18n } from 'i18next';
import { DATE_FORMATS, setDateFormat, type DateFormat } from '../i18n/dateFormat';

/**
 * The service pack's catalog: which services the pack ships, their category
 * and the authority that bills them, plus the text namespaces the pack
 * provides. The SPA itself holds nothing service-specific; it reads
 * `/content/catalog.json` once at startup and adds the pack's texts
 * (`/content/locales/<lang>/<namespace>.json`) to i18next before the first render.
 *
 * Part of the platform API (catalog format v1). Strict like the form
 * definitions: an unknown key or value refuses the whole catalog, and the SPA
 * then runs without pack texts rather than with half of them.
 */
export interface Catalog {
  version: 1;
  /** The pack's UI languages, default first; `['en', 'ar']` when the catalog names none. */
  languages: string[];
  /** i18n namespaces under /content/locales/<lang>/; `catalog` and `names` are always among them. */
  namespaces: string[];
  services: Record<string, { category: CategoryId; issuer: string }>;
  issuers: Record<string, { tone: Tone }>;
  /** How dates are shown and typed (optional): absent = the locale's default. */
  dateFormat?: DateFormat;
}

/** The life-event categories of the services page (core; see services/categories.ts). */
export const CATEGORY_IDS = [
  'business',
  'family',
  'property',
  'travel',
  'social',
  'other',
] as const;
export type CategoryId = (typeof CATEGORY_IDS)[number];

/** Colour of an issuer's payment header, from the design tokens. */
export const TONES = ['primary', 'ok'] as const;
export type Tone = (typeof TONES)[number];

/** The languages the core ships texts for. */
export const CORE_LANGUAGES = ['en', 'ar', 'es'] as const;

/** What a pack without a `languages` key offers. */
export const DEFAULT_LANGUAGES: readonly string[] = ['en', 'ar'];

/** Where nginx (and the Vite dev server) serve the service content. */
export const CONTENT_PATH = '/content';

const ID = /^[a-z][a-z0-9-]{0,62}$/;
const KEY = /^[A-Za-z][A-Za-z0-9_]{0,62}$/;
const REQUIRED_NAMESPACES = ['catalog', 'names'];

export class InvalidCatalog extends Error {}

function fail(message: string): never {
  throw new InvalidCatalog(message);
}

function object(value: unknown, what: string, allowed?: string[]): Record<string, unknown> {
  if (typeof value !== 'object' || value === null || Array.isArray(value))
    fail(`${what} must be an object`);
  if (allowed) {
    const unknownKey = Object.keys(value).find((k) => !allowed.includes(k));
    if (unknownKey) fail(`${what} has an unknown key '${unknownKey}'`);
  }
  return value as Record<string, unknown>;
}

function member<T extends string>(value: unknown, allowed: readonly T[], what: string): T {
  if (!allowed.includes(value as T)) fail(`${what} must be one of ${allowed.join(', ')}`);
  return value as T;
}

function parseLanguages(value: unknown): string[] {
  if (!Array.isArray(value) || value.length === 0) fail('languages must be a non-empty list');
  const seen = new Set<string>();
  for (const lang of value) {
    if (!(CORE_LANGUAGES as readonly unknown[]).includes(lang))
      fail(`languages has an unknown language '${String(lang)}'`);
    if (seen.has(lang)) fail(`languages lists '${lang}' twice`);
    seen.add(lang);
  }
  if (!seen.has('en')) fail("languages must include 'en'");
  return [...seen];
}

/** Checks a fetched catalog against format v1. */
export function parseCatalog(raw: unknown): Catalog {
  const root = object(raw, 'catalog', [
    '$comment',
    'version',
    'languages',
    'namespaces',
    'services',
    'issuers',
    'dateFormat',
  ]);
  if (root.version !== 1) fail('version must be 1');
  if (!Array.isArray(root.namespaces)) fail('namespaces must be a list');
  const namespaces = root.namespaces.map((ns, i) => {
    if (typeof ns !== 'string' || !ID.test(ns)) fail(`namespaces[${i}] is invalid`);
    return ns;
  });
  for (const ns of REQUIRED_NAMESPACES) {
    if (!namespaces.includes(ns)) fail(`namespaces must include '${ns}'`);
  }
  const languages =
    root.languages === undefined ? [...DEFAULT_LANGUAGES] : parseLanguages(root.languages);
  const issuers: Catalog['issuers'] = {};
  for (const [id, value] of Object.entries(object(root.issuers, 'issuers'))) {
    if (!ID.test(id)) fail(`issuer id '${id}' is invalid`);
    const issuer = object(value, `issuers.${id}`, ['tone']);
    issuers[id] = { tone: member(issuer.tone, TONES, `issuers.${id}.tone`) };
  }
  const services: Catalog['services'] = {};
  for (const [key, value] of Object.entries(object(root.services, 'services'))) {
    if (!KEY.test(key)) fail(`service key '${key}' is invalid`);
    const service = object(value, `services.${key}`, ['category', 'issuer']);
    const issuer = service.issuer;
    if (typeof issuer !== 'string' || !issuers[issuer])
      fail(`services.${key}.issuer names no issuer`);
    services[key] = {
      category: member(service.category, CATEGORY_IDS, `services.${key}.category`),
      issuer,
    };
  }
  const dateFormat =
    root.dateFormat === undefined ? undefined : member(root.dateFormat, DATE_FORMATS, 'dateFormat');
  return {
    version: 1,
    languages,
    namespaces,
    services,
    issuers,
    ...(dateFormat ? { dateFormat } : {}),
  };
}

let current: Catalog | null = null;

/** The loaded catalog, or null when the pack could not be read. */
export function catalog(): Catalog | null {
  return current;
}

/** A service's category; services the pack does not list fall under `other`. */
export function categoryOf(processDefinitionKey: string): CategoryId {
  return current?.services[processDefinitionKey]?.category ?? 'other';
}

/** The issuer that bills a service, with its tone, if the pack lists the service. */
export function issuerOf(processDefinitionKey: string): { id: string; tone: Tone } | null {
  const id = current?.services[processDefinitionKey]?.issuer;
  return id && current ? { id, tone: current.issuers[id].tone } : null;
}

/**
 * Reads the catalog and every pack namespace in each of the pack's languages
 * into i18next, and returns those languages. Never throws: a missing or
 * invalid pack is logged, and the SPA runs on core texts in English only (pack
 * text keys then show as keys, which is visible).
 */
export async function loadPack(i18n: I18n): Promise<string[]> {
  try {
    const res = await fetch(`${CONTENT_PATH}/catalog.json`, {
      headers: { Accept: 'application/json' },
    });
    if (!res.ok) throw new Error(`catalog.json: ${res.status}`);
    const loaded = parseCatalog(await res.json());
    current = loaded;
    setDateFormat(loaded.dateFormat ?? null);
    const bundles = loaded.namespaces.flatMap((ns) =>
      loaded.languages.map((lang) => ({ ns, lang })),
    );
    await Promise.all(
      bundles.map(async ({ ns, lang }) => {
        const r = await fetch(`${CONTENT_PATH}/locales/${lang}/${ns}.json`, {
          headers: { Accept: 'application/json' },
        });
        if (!r.ok) {
          console.warn(`Service pack has no ${lang}/${ns}.json (${r.status})`);
          return;
        }
        i18n.addResourceBundle(lang, ns, await r.json(), true, true);
      }),
    );
    return loaded.languages;
  } catch (e) {
    current = null;
    setDateFormat(null);
    console.error('Service pack not loaded; running on core texts only.', e);
    return ['en'];
  }
}
