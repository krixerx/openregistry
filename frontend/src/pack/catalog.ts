import type { i18n as I18n } from 'i18next';
import { DATE_FORMATS, setDateFormat, type DateFormat } from '../i18n/dateFormat';

/**
 * What `/content/catalog.json` says about the services: category, issuer, languages and text files
 * (docs/frontend.md, "Service catalog and texts").
 */
export interface Catalog {
  version: 1;
  /** Default first. */
  languages: string[];
  /** Always with `catalog` and `names`. */
  namespaces: string[];
  services: Record<string, { category: CategoryId; issuer: string }>;
  issuers: Record<string, { tone: Tone }>;
  /** Without it, as is usual in the language. */
  dateFormat?: DateFormat;
}

/** Described in services/categories.ts. */
export const CATEGORY_IDS = [
  'business',
  'family',
  'property',
  'travel',
  'social',
  'other',
] as const;
export type CategoryId = (typeof CATEGORY_IDS)[number];

/** Of the issuer's header on the payment page. */
export const TONES = ['primary', 'ok'] as const;
export type Tone = (typeof TONES)[number];

export const CORE_LANGUAGES = ['en', 'ar', 'es'] as const;

/** For a catalog without `languages`. */
export const DEFAULT_LANGUAGES: readonly string[] = ['en', 'ar'];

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

/** Refuses the whole catalog for one unknown key or value. */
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

/** Null when it could not be read. */
export function catalog(): Catalog | null {
  return current;
}

/** `other` for a service that is not in the catalog. */
export function categoryOf(processDefinitionKey: string): CategoryId {
  return current?.services[processDefinitionKey]?.category ?? 'other';
}

/** Null for a service that is not in the catalog. */
export function issuerOf(processDefinitionKey: string): { id: string; tone: Tone } | null {
  const id = current?.services[processDefinitionKey]?.issuer;
  return id && current ? { id, tone: current.issuers[id].tone } : null;
}

/**
 * Adds the service texts to i18next and returns the languages. Never throws: without a valid
 * catalog the portal runs in English, and service texts show as keys.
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
