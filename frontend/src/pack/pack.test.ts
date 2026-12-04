import { existsSync, readFileSync, readdirSync } from 'node:fs';
import { resolve } from 'node:path';
import { describe, expect, it } from 'vitest';
import { parseDefinition, type FormDefinition } from '../forms/schema/definition';
import { parseCatalog } from './catalog';
import { packLanguages } from './packLanguages';
import { CONTENT, DOCUMENTS_JSON, PROCESSES } from './paths';

const PACK = CONTENT;
const CORE_LOCALES = resolve(__dirname, '../i18n/locales');
const LANGS = packLanguages(CONTENT);
const PLURAL = /_(zero|one|two|few|many|other)$/;

function json(path: string): Record<string, unknown> {
  return JSON.parse(readFileSync(path, 'utf-8'));
}

/** Every leaf key of a locale file, dotted. */
function leafKeys(value: unknown, prefix = ''): string[] {
  if (typeof value !== 'object' || value === null) return [prefix];
  return Object.entries(value).flatMap(([k, v]) => leafKeys(v, prefix ? `${prefix}.${k}` : k));
}

function packKeys(lang: string, ns: string): Set<string> {
  return new Set(leafKeys(json(resolve(PACK, 'locales', lang, `${ns}.json`))));
}

function coreKeys(lang: string, ns: string): Set<string> {
  return new Set(leafKeys(json(resolve(CORE_LOCALES, lang, `${ns}.json`))));
}

/** Every text key a form definition uses, as `[namespace or null, key]`. */
function textKeys(d: FormDefinition): string[] {
  const keys: (string | undefined)[] = [
    d.intro.edit,
    d.intro.readOnly,
    d.intro.resubmission,
    d.banner?.title,
  ];
  for (const s of d.summary) {
    keys.push(s.label, s.template?.key, s.item, ...Object.values(s.options ?? {}));
  }
  for (const f of d.fields) {
    keys.push(f.label, f.hint, f.placeholder, f.requiredMessage, f.rangeMessage, f.emailMessage);
    keys.push(f.requiredWhenListed?.message, f.source?.label, f.source?.error);
    keys.push(f.file?.dropLabel, f.file?.existingFilename);
    const c = f.contacts;
    if (c) {
      keys.push(c.legend, c.namePlaceholder, c.emailPlaceholder, c.add, c.removeAria);
      keys.push(c.nameMessage, c.emailMessage, c.duplicateMessage, c.notField?.message);
    }
    for (const o of f.options ?? []) keys.push(o.label, o.hint);
    const t = f.table;
    if (t) {
      keys.push(
        t.legend,
        t.add,
        t.removeAria,
        t.requiredMessage,
        t.incompleteMessage,
        t.formatMessage,
      );
      keys.push(...t.columns.map((col) => col.placeholder));
    }
  }
  for (const f of d.fields) keys.push(...(f.labelWhen ?? []).map((l) => l.label));
  const pd = d.printDocument;
  if (pd) {
    const h = pd.header;
    keys.push(...h.lines, h.title, h.subtitle, h.legal, h.note, ...pd.footer);
    for (const sec of pd.sections) {
      keys.push(sec.title, sec.hint);
      for (const row of sec.rows) {
        keys.push(row.label);
        for (const c of row.cells) {
          if (c.kind === 'text') keys.push(c.text);
          else if (c.kind === 'signature' || c.kind === 'stamp' || c.kind === 'today') {
            keys.push(c.caption);
          } else if (c.kind === 'value') keys.push(c.caption);
          else if (c.kind === 'choice') {
            keys.push(c.caption, c.lead, ...c.options.map((o) => o.label));
          } else {
            for (const col of c.columns) {
              keys.push(col.caption, ...(col.options ?? []).map((o) => o.label));
            }
          }
        }
      }
    }
  }
  for (const n of d.notices) keys.push(n.label, n.text);
  for (const r of d.rules) keys.push(r.message);
  for (const a of d.actions) keys.push(a.label, a.resubmitLabel, a.workingLabel, a.confirmLabel);
  return keys.filter((k): k is string => !!k);
}

/** A key exists when it is a leaf, or exists as plural forms (`_one`, `_other`). */
function has(keys: Set<string>, key: string): boolean {
  return keys.has(key) || (keys.has(`${key}_one`) && keys.has(`${key}_other`));
}

describe('the pack', () => {
  const catalog = parseCatalog(json(resolve(PACK, 'catalog.json')));

  it('has a locales folder for exactly the declared languages', () => {
    const dirs = readdirSync(resolve(PACK, 'locales'), { withFileTypes: true })
      .filter((d) => d.isDirectory())
      .map((d) => d.name);
    const undeclared = dirs
      .filter((d) => !LANGS.includes(d))
      .map((d) => `${d}/ is not a declared language`);
    const missing = LANGS.filter((l) => !dirs.includes(l)).map((l) => `${l}/ is missing`);
    expect([...undeclared, ...missing], `declared: ${LANGS.join(', ')}`).toEqual([]);
  });

  it('has every catalog namespace in every language, with the same keys', () => {
    // Plural forms differ per language (Arabic has six, Spanish three), so compare the base keys.
    const base = (lang: string, ns: string) =>
      new Set([...packKeys(lang, ns)].map((k) => k.replace(PLURAL, '')));
    const problems: string[] = [];
    for (const ns of catalog.namespaces) {
      const en = base('en', ns);
      for (const lang of LANGS.filter((l) => l !== 'en')) {
        if (!existsSync(resolve(PACK, 'locales', lang, `${ns}.json`))) {
          problems.push(`${lang}/${ns}.json is missing`);
          continue;
        }
        const keys = base(lang, ns);
        for (const key of en) if (!keys.has(key)) problems.push(`${lang}/${ns}.json lacks ${key}`);
        for (const key of keys)
          if (!en.has(key)) problems.push(`${lang}/${ns}.json has extra ${key}`);
      }
    }
    expect(problems).toEqual([]);
  });

  it('has every text a form definition uses, in every language', () => {
    const forms = readdirSync(resolve(PACK, 'forms')).filter((f) => f.endsWith('.json'));
    for (const file of forms) {
      const id = file.replace(/\.json$/, '');
      const d = parseDefinition(json(resolve(PACK, 'forms', file)), id);
      expect(catalog.namespaces, `${id} namespace in the catalog`).toContain(d.i18n);
      for (const lang of LANGS) {
        for (const key of textKeys(d)) {
          const [ns, local] = key.includes(':') ? key.split(':') : [d.i18n, key];
          const keys = ns === d.i18n ? packKeys(lang, ns) : coreKeys(lang, ns);
          expect(has(keys, local), `${id}: ${lang} ${ns}:${local}`).toBe(true);
        }
      }
    }
  });

  it('backs every form rule with an engine if on the same field (no client/engine drift)', () => {
    const processes = PROCESSES;
    const schemas = new Map<string, Record<string, unknown>>();
    for (const dir of readdirSync(processes)) {
      const at = resolve(processes, dir, 'schemas');
      let files: string[] = [];
      try {
        files = readdirSync(at).filter((f) => f.endsWith('.json'));
      } catch {
        continue;
      }
      for (const file of files) {
        const schema = json(resolve(at, file));
        if (typeof schema['x-form'] === 'string') schemas.set(schema['x-form'], schema);
      }
    }
    /** The fields an `if` entry's `then` / `else` constrain. */
    const constrained = (entry: Record<string, unknown>): string[] =>
      ['then', 'else'].flatMap((branch) => {
        const b = entry[branch] as { properties?: object; required?: string[] } | undefined;
        return b ? [...Object.keys(b.properties ?? {}), ...(b.required ?? [])] : [];
      });
    const forms = readdirSync(resolve(PACK, 'forms')).filter((f) => f.endsWith('.json'));
    for (const file of forms) {
      const id = file.replace(/\.json$/, '');
      const d = parseDefinition(json(resolve(PACK, 'forms', file)), id);
      if (d.rules.length === 0) continue;
      const schema = schemas.get(id);
      expect(schema, `${id}: an engine value schema`).toBeDefined();
      const ifs = ((schema!.allOf ?? []) as Record<string, unknown>[]).filter((e) => e.if);
      for (const rule of d.rules) {
        expect(
          ifs.some((e) => constrained(e).includes(rule.field)),
          `${id}: rule on ${rule.field} (${rule.message}) has an engine if/then`,
        ).toBe(true);
      }
    }
  });

  it('translates every display name the BPMN models give', () => {
    const processes = PROCESSES;
    const named = /<bpmn:(\w+)\b[^>]*?\sname="([^"]*)"/g;
    const notShown = new Set(['sequenceFlow', 'message', 'signal', 'error', 'textAnnotation']);
    const unescape = (v: string) =>
      v
        .replace(/&quot;/g, '"')
        .replace(/&apos;/g, "'")
        .replace(/&lt;/g, '<')
        .replace(/&gt;/g, '>')
        .replace(/&amp;/g, '&');
    const bpmnNames = new Set<string>();
    for (const dir of readdirSync(processes)) {
      for (const file of readdirSync(resolve(processes, dir)).filter((f) => f.endsWith('.bpmn'))) {
        const xml = readFileSync(resolve(processes, dir, file), 'utf-8');
        for (const [, tag, name] of xml.matchAll(named)) {
          if (!notShown.has(tag)) bpmnNames.add(unescape(name));
        }
      }
    }
    expect(bpmnNames.size).toBeGreaterThan(0);
    for (const lang of LANGS) {
      const names = json(resolve(PACK, 'locales', lang, 'names.json'));
      const missing = [...bpmnNames].filter((n) => typeof names[n] !== 'string');
      expect(missing, `${lang}/names.json`).toEqual([]);
    }
  });

  it('files uploads only under declared applicant categories, and names every category', () => {
    const declared = json(DOCUMENTS_JSON).categories as Record<string, { by: string }>;
    const applicant = Object.keys(declared).filter((c) => declared[c].by === 'applicant');
    const forms = readdirSync(resolve(PACK, 'forms')).filter((f) => f.endsWith('.json'));
    for (const file of forms) {
      const d = parseDefinition(json(resolve(PACK, 'forms', file)), file.replace(/\.json$/, ''));
      for (const f of d.fields) {
        if (f.file) expect(applicant, `${file}: ${f.name}`).toContain(f.file.category);
      }
    }
    for (const lang of LANGS) {
      const keys = packKeys(lang, 'catalog');
      for (const category of Object.keys(declared)) {
        expect(keys.has(`documents.${category}`), `${lang} label for ${category}`).toBe(true);
      }
    }
  });

  it('describes every catalog service and issuer in the catalog texts', () => {
    for (const lang of LANGS) {
      const keys = packKeys(lang, 'catalog');
      for (const key of Object.keys(catalog.services)) {
        expect(keys.has(`services.${key}.summary`), `${lang} ${key} summary`).toBe(true);
        expect(keys.has(`services.${key}.fee`), `${lang} ${key} fee`).toBe(true);
      }
      for (const id of Object.keys(catalog.issuers)) {
        expect(keys.has(`issuers.${id}.name`), `${lang} issuer ${id}`).toBe(true);
      }
    }
  });
});
