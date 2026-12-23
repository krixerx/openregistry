import { existsSync, readFileSync, readdirSync } from 'node:fs';
import { resolve } from 'node:path';
import { describe, expect, it } from 'vitest';
import { readCamundaForm } from '../form-renderer/schema/camundaForm';
import { parseCatalog } from './catalog';
import { packLanguages } from './packLanguages';
import {
  certificateNameProblems,
  formRefProblems,
  formTextProblems,
  leafKeys,
  namespaceProblems,
  packForm,
  packFormFiles,
  packFormIds,
  ruleProblems,
  textKeys,
  uploadProblems,
} from './packForms';
import { CONTENT, DOCUMENTS_JSON, PROCESSES } from './paths';

const PACK = CONTENT;
const CORE_LOCALES = resolve(__dirname, '../i18n/locales');
const LANGS = packLanguages(CONTENT);
const PLURAL = /_(zero|one|two|few|many|other)$/;

function json(path: string): Record<string, unknown> {
  return JSON.parse(readFileSync(path, 'utf-8'));
}

function packKeys(lang: string, ns: string): Set<string> {
  return new Set(leafKeys(json(resolve(PACK, 'locales', lang, `${ns}.json`))));
}

function coreKeys(lang: string, ns: string): Set<string> {
  return new Set(leafKeys(json(resolve(CORE_LOCALES, lang, `${ns}.json`))));
}

/** Every service form, read and checked like the portal does. */
function forms() {
  return [...packFormFiles().entries()].map(([id, file]) => ({
    id,
    service: file.service,
    ...readCamundaForm(packForm(id), id),
  }));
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

  it('names every service form by a deployment-bound form ref in its own folder', () => {
    const problems: string[] = [];
    for (const service of readdirSync(PROCESSES)) {
      const files = readdirSync(resolve(PROCESSES, service));
      const bpmn = files
        .filter((f) => f.endsWith('.bpmn'))
        .map((f) => readFileSync(resolve(PROCESSES, service, f), 'utf-8'));
      const own = new Set(files.filter((f) => f.endsWith('.form')).map((f) => f.slice(0, -5)));
      problems.push(...formRefProblems(service, bpmn, own));
    }
    expect(problems).toEqual([]);
  });

  it('gives every form a text namespace of its own', () => {
    const core = readdirSync(resolve(CORE_LOCALES, 'en')).map((f) => f.replace(/\.json$/, ''));
    const reserved = new Set([...core, ...catalog.namespaces]);
    expect(namespaceProblems(packFormIds(), reserved)).toEqual([]);
  });

  it('reads every form as a Camunda form named after its file', () => {
    expect(forms().map((f) => f.definition.form)).toEqual([...packFormFiles().keys()]);
  });

  it('has every text a form uses in every declared language, and no other', () => {
    const problems = forms().flatMap(({ id, definition, texts }) =>
      formTextProblems(id, texts, textKeys(definition), LANGS, coreKeys),
    );
    expect(problems).toEqual([]);
  });

  it('backs every form rule with an engine if on the same field (no client/engine drift)', () => {
    const schemas = new Map<string, Record<string, unknown>>();
    for (const dir of readdirSync(PROCESSES)) {
      const at = resolve(PROCESSES, dir, 'schemas');
      if (!existsSync(at)) continue;
      for (const file of readdirSync(at).filter((f) => f.endsWith('.json'))) {
        const schema = json(resolve(at, file));
        // A record-backed form's rules are backed by its full schema, not the engine-scope one.
        if (schema['x-scope'] === 'engine') continue;
        if (typeof schema['x-form'] === 'string') schemas.set(schema['x-form'], schema);
      }
    }
    const problems = forms().flatMap(({ id, definition }) =>
      ruleProblems(definition, schemas.get(id)),
    );
    expect(problems).toEqual([]);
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
    expect(forms().flatMap(({ definition }) => uploadProblems(definition, applicant))).toEqual([]);
    for (const lang of LANGS) {
      const keys = packKeys(lang, 'catalog');
      for (const category of Object.keys(declared)) {
        expect(keys.has(`documents.${category}`), `${lang} label for ${category}`).toBe(true);
      }
    }
  });

  it('names the certificate of every service that issues one, in every language', () => {
    const bpmn = readdirSync(PROCESSES).flatMap((service) =>
      readdirSync(resolve(PROCESSES, service))
        .filter((f) => f.endsWith('.bpmn'))
        .map((f) => readFileSync(resolve(PROCESSES, service, f), 'utf-8')),
    );
    expect(bpmn.filter((xml) => xml.includes('issue_certificate')).length).toBeGreaterThan(0);
    expect(
      LANGS.flatMap((lang) => certificateNameProblems(bpmn, lang, packKeys(lang, 'catalog'))),
    ).toEqual([]);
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
