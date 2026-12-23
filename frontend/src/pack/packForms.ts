import { readdirSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import { modelOf, type FormTexts } from '../form-renderer/schema/camundaForm';
import type { FormDefinition } from '../form-renderer/schema/definition';
import { PROCESSES } from './paths';

/**
 * The service forms (`cib7/.../processes/<service>/<id>.form`) as the tests
 * read them, and the checks the pack tests run on them. Each check returns its
 * problems, so a test can run it on the real files and on a broken fixture.
 */
export function packFormFiles(): Map<string, { service: string; path: string }> {
  const files = new Map<string, { service: string; path: string }>();
  for (const service of readdirSync(PROCESSES)) {
    for (const file of readdirSync(join(PROCESSES, service))) {
      if (file.endsWith('.form')) {
        files.set(file.slice(0, -'.form'.length), {
          service,
          path: join(PROCESSES, service, file),
        });
      }
    }
  }
  return files;
}

/** Every `.form` file as [service, form id], duplicates across services kept. */
export function packFormIds(): [string, string][] {
  return readdirSync(PROCESSES).flatMap((service) =>
    readdirSync(join(PROCESSES, service))
      .filter((file) => file.endsWith('.form'))
      .map((file): [string, string] => [service, file.slice(0, -'.form'.length)]),
  );
}

/**
 * A form's texts become the i18next namespace named after its id, so the id
 * must not be a core or catalog namespace, and no two services may share it.
 */
export function namespaceProblems(forms: [string, string][], reserved: Set<string>): string[] {
  const problems: string[] = [];
  const seen = new Map<string, string>();
  for (const [service, id] of forms) {
    if (reserved.has(id)) problems.push(`${service}: form id ${id} is a core text namespace`);
    const other = seen.get(id);
    if (other) problems.push(`${service}: form id ${id} is also a form of ${other}`);
    else seen.set(id, service);
  }
  return problems;
}

/** A service form's raw JSON. */
export function packForm(id: string): Record<string, unknown> {
  const file = packFormFiles().get(id);
  if (!file) throw new Error(`no service form '${id}'`);
  return JSON.parse(readFileSync(file.path, 'utf-8'));
}

/** A service form's model, not yet checked, for tests that change it before parsing. */
export function packFormModel(id: string): Record<string, unknown> {
  return modelOf(packForm(id)).model;
}

/** A service form's texts by language. */
export function packFormTexts(id: string): FormTexts {
  return modelOf(packForm(id)).texts;
}

const USER_TASK = /<bpmn:userTask\b([^>]*)>/g;
const FORM_REF = /\bcamunda:formRef="([^"]*)"/;
const FORM_REF_BINDING = /\bcamunda:formRefBinding="([^"]*)"/;
const FORM_KEY = /\bcamunda:formKey=/;
const TASK_ID = /\bid="([^"]*)"/;

/**
 * Each user task of a service names a form of the same folder by form ref,
 * bound to the deployment, and every form of the folder is named by a task.
 */
export function formRefProblems(service: string, bpmn: string[], forms: Set<string>): string[] {
  const problems: string[] = [];
  const named = new Set<string>();
  for (const xml of bpmn) {
    for (const [, attributes] of xml.matchAll(USER_TASK)) {
      const task = TASK_ID.exec(attributes)?.[1] ?? '?';
      if (FORM_KEY.test(attributes)) problems.push(`${service} ${task}: uses camunda:formKey`);
      const ref = FORM_REF.exec(attributes)?.[1];
      if (!ref) {
        problems.push(`${service} ${task}: has no camunda:formRef`);
        continue;
      }
      named.add(ref);
      if (FORM_REF_BINDING.exec(attributes)?.[1] !== 'deployment') {
        problems.push(`${service} ${task}: formRefBinding is not deployment`);
      }
      if (!forms.has(ref)) problems.push(`${service} ${task}: no ${ref}.form in the folder`);
    }
  }
  for (const form of forms) {
    if (!named.has(form)) problems.push(`${service}: ${form}.form is named by no user task`);
  }
  return problems;
}

const PLURAL = /_(zero|one|two|few|many|other)$/;

/** Every leaf key of a text namespace, dotted. */
export function leafKeys(value: unknown, prefix = ''): string[] {
  if (typeof value !== 'object' || value === null) return [prefix];
  return Object.entries(value).flatMap(([k, v]) => leafKeys(v, prefix ? `${prefix}.${k}` : k));
}

const PROCESS_ID = /<bpmn:process\b[^>]*?\bid="([^"]*)"/;

/** Every service whose model issues a certificate has the certificate's name in the catalog texts. */
export function certificateNameProblems(
  bpmn: string[],
  lang: string,
  catalogKeys: Set<string>,
): string[] {
  return bpmn
    .filter((xml) => xml.includes('/rpc/issue_certificate<'))
    .map((xml) => `certificates.${PROCESS_ID.exec(xml)?.[1] ?? '?'}`)
    .filter((key) => !catalogKeys.has(key))
    .map((key) => `${lang}/catalog.json lacks ${key}`);
}

/** A key exists when it is a leaf, or exists as plural forms (`_one`, `_other`). */
export function hasKey(keys: Set<string>, key: string): boolean {
  return keys.has(key) || (keys.has(`${key}_one`) && keys.has(`${key}_other`));
}

/**
 * A form holds texts for exactly the declared languages, each with the
 * English keys (plural forms compared by their base key), and every key it
 * uses: its own in its texts, a prefixed one (`common:…`) in the core.
 */
export function formTextProblems(
  id: string,
  texts: FormTexts,
  used: string[],
  languages: string[],
  coreKeys: (lang: string, ns: string) => Set<string>,
): string[] {
  const problems: string[] = [];
  for (const lang of Object.keys(texts)) {
    if (!languages.includes(lang)) problems.push(`${id}: texts for undeclared language ${lang}`);
  }
  const base = (lang: string) => new Set(leafKeys(texts[lang]).map((k) => k.replace(PLURAL, '')));
  for (const lang of languages) {
    if (!texts[lang]) {
      problems.push(`${id}: no ${lang} texts`);
      continue;
    }
    if (lang !== 'en' && texts.en) {
      const en = base('en');
      const keys = base(lang);
      for (const key of en) if (!keys.has(key)) problems.push(`${id}: ${lang} lacks ${key}`);
      for (const key of keys) if (!en.has(key)) problems.push(`${id}: ${lang} has extra ${key}`);
    }
    const own = new Set(leafKeys(texts[lang]));
    for (const key of used) {
      const [ns, local] = key.includes(':') ? key.split(':') : [id, key];
      const keys = ns === id ? own : coreKeys(lang, ns);
      if (!hasKey(keys, local)) problems.push(`${id}: ${lang} has no text for ${ns}:${local}`);
    }
  }
  return problems;
}

/** Every text key a form uses. */
export function textKeys(d: FormDefinition): string[] {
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

/** The fields an engine value schema's `if` entries constrain in their `then` / `else`. */
function constrained(schema: Record<string, unknown> | undefined): Set<string> {
  const ifs = ((schema?.allOf ?? []) as Record<string, unknown>[]).filter((e) => e.if);
  return new Set(
    ifs.flatMap((entry) =>
      ['then', 'else'].flatMap((branch) => {
        const b = entry[branch] as { properties?: object; required?: string[] } | undefined;
        return b ? [...Object.keys(b.properties ?? {}), ...(b.required ?? [])] : [];
      }),
    ),
  );
}

/** Every form rule has a matching engine `if` on the same field, so client and engine agree. */
export function ruleProblems(d: FormDefinition, schema?: Record<string, unknown>): string[] {
  if (d.rules.length === 0) return [];
  if (!schema) return [`${d.form}: rules but no engine value schema`];
  const fields = constrained(schema);
  return d.rules
    .filter((rule) => !fields.has(rule.field))
    .map((rule) => `${d.form}: rule on ${rule.field} has no engine if/then`);
}

/** Every upload goes under a category the backend accepts from applicants. */
export function uploadProblems(d: FormDefinition, applicantCategories: string[]): string[] {
  return d.fields
    .filter((f) => f.file && !applicantCategories.includes(f.file.category))
    .map((f) => `${d.form}: ${f.name} uploads under ${f.file!.category}`);
}
