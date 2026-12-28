import type { CamundaVariables } from '../../api/tasksApi';
import {
  activeSource,
  fieldShown,
  holds,
  listEntries,
  present,
  type Action,
  type Field,
  type FormDefinition,
  type FormState,
  type Column,
  type Rule,
} from './definition';
import { evaluate } from './conditions';

export interface Contact {
  name: string;
  email: string;
}

/** New (`pendingKey`) or kept from an earlier round. */
export interface UploadValue {
  pendingKey?: string;
  attachmentId?: string;
  filename: string;
  contentType: string;
  size: number;
}

/** Column name to text. */
export type TableRow = Record<string, string>;

export type InputValue = string | Contact[] | TableRow[] | UploadValue | null;

export type Inputs = Record<string, InputValue>;

/** A text key and its values. */
export interface FormError {
  key: string;
  values?: Record<string, string>;
}

/** The field and the first rule it breaks. */
export interface FieldError extends FormError {
  field: string;
}

/** The same rule as `email` in schemas/core-v1.json. */
const EMAIL = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

/** The same rules as in schemas/core-v1.json. */
const COLUMN_RULES: Record<string, RegExp> = {
  personalCodeEE: /^[0-9]{11}$/,
};

/** The same rule as `time24` in schemas/core-v1.json. */
const TIME24 = /^([01][0-9]|2[0-3]):[0-5][0-9]$/;

/** As `isoDate` in schemas/core-v1.json, but 29 February only in a leap year. */
export function isIsoDate(value: string): boolean {
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(value);
  if (!m) return false;
  const [y, mo, d] = [Number(m[1]), Number(m[2]), Number(m[3])];
  if (mo < 1 || mo > 12 || d < 1) return false;
  const days = new Date(Date.UTC(y, mo, 0)).getUTCDate();
  return d <= days;
}

/** In local time, never UTC. */
export function today(now: Date = new Date()): string {
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())}`;
}

export function emptyRow(field: Field): TableRow {
  return Object.fromEntries(field.table!.columns.map((c) => [c.name, c.default ?? '']));
}

export function columnShown(column: Column, row: TableRow): boolean {
  return evaluate(column.when, { inputs: {}, data: {}, row });
}

/**
 * A file field starts with the upload of an earlier round, so a resubmission need not send it
 * again.
 */
export function initialInputs(
  definition: FormDefinition,
  data: Record<string, unknown>,
  existingName: (key: string) => string,
): Inputs {
  const inputs: Inputs = {};
  for (const f of definition.fields) {
    if (f.type === 'display') continue;
    if (f.type === 'contacts') {
      inputs[f.name] = listEntries(data[f.name]).map((e) => ({
        name: typeof e.name === 'string' ? e.name : '',
        email: typeof e.email === 'string' ? e.email : '',
      }));
    } else if (f.type === 'rows') {
      const rows: TableRow[] = listEntries(data[f.name]).map((e) =>
        Object.fromEntries(
          f.table!.columns.map((c) => [
            c.name,
            typeof e[c.name] === 'string'
              ? (e[c.name] as string)
              : typeof e[c.name] === 'number' && c.type === 'number'
                ? String(e[c.name])
                : '',
          ]),
        ),
      );
      while (rows.length < f.table!.minRows) rows.push(emptyRow(f));
      inputs[f.name] = rows;
    } else if (f.type === 'radio') {
      const raw = data[f.name];
      const match = f.options!.find(
        (o) => typeof raw === 'string' && o.value === raw.toLowerCase(),
      );
      inputs[f.name] = match?.value ?? f.default ?? f.options![0].value;
    } else if (f.type === 'checkbox') {
      const raw = data[f.name];
      inputs[f.name] =
        raw === true || raw === 'true'
          ? 'true'
          : raw === false || raw === 'false'
            ? 'false'
            : (f.default ?? 'false');
    } else if (f.type === 'file') {
      const id = data[f.file!.existingVariable];
      inputs[f.name] =
        typeof id === 'string' && id.length > 0
          ? {
              attachmentId: id,
              filename: existingName(f.file!.existingFilename),
              contentType: 'application/octet-stream',
              size: 0,
            }
          : null;
    } else {
      inputs[f.name] = present(data[f.name]) ? String(data[f.name]) : (f.default ?? '');
    }
  }
  for (const f of definition.fields) {
    if (!f.defaultWhen || present(data[f.name])) continue;
    const value = computedDefault(f, inputs, data);
    if (value !== undefined) inputs[f.name] = value;
  }
  for (const f of definition.fields) {
    if (f.table?.countFrom) {
      inputs[f.name] = resizeRows(f, inputs[f.name] as TableRow[], inputs[f.table.countFrom]);
    }
  }
  return derivedCells(definition, null, inputs);
}

/** From the first source whose `when` holds. */
function fillValue(column: Column, inputs: Inputs): string {
  const source = column.fillFrom!.find((s) => holds(s.when, { inputs, data: {} }));
  const value = source ? inputs[source.field] : '';
  return typeof value === 'string' ? value.trim() : '';
}

/**
 * Fills the `fillFrom` and `followFirst` cells that are empty or still hold what they were given;
 * `lockFirst` cells always. `before` is null when the form starts.
 */
export function derivedCells(
  definition: FormDefinition,
  before: Inputs | null,
  after: Inputs,
): Inputs {
  let next = after;
  for (const f of definition.fields) {
    const columns = f.table?.columns.filter((c) => c.fillFrom || c.followFirst) ?? [];
    if (columns.length === 0 || !Array.isArray(after[f.name])) continue;
    const rows = (after[f.name] as TableRow[]).map((row) => ({ ...row }));
    const old = before && Array.isArray(before[f.name]) ? (before[f.name] as TableRow[]) : null;
    let changed = false;
    const set = (row: TableRow, column: string, value: string) => {
      if (row[column] !== value) {
        row[column] = value;
        changed = true;
      }
    };
    for (const c of columns) {
      if (c.fillFrom && rows[0]) {
        const value = fillValue(c, after);
        const cell = rows[0][c.name] ?? '';
        if (c.lockFirst) set(rows[0], c.name, value);
        else if (!before) {
          if (cell === '') set(rows[0], c.name, value);
        } else {
          const previous = fillValue(c, before);
          if (value !== previous && (cell === previous || cell === '')) set(rows[0], c.name, value);
        }
      }
      if (c.followFirst && rows[0]) {
        const first = rows[0][c.name] ?? '';
        const previous = old?.[0]?.[c.name] ?? '';
        for (let i = 1; i < rows.length; i++) {
          const cell = rows[i][c.name] ?? '';
          const fresh = !before || !old || i >= old.length;
          if (fresh) {
            if (cell === '' || cell === (c.default ?? '')) set(rows[i], c.name, first);
          } else if (first !== previous && (cell === previous || cell === '')) {
            set(rows[i], c.name, first);
          }
        }
      }
    }
    if (changed) next = { ...next, [f.name]: rows };
  }
  return next;
}

/** Hidden cells are blanked and empty rows dropped. */
export function trimmedRows(field: Field, value: InputValue): TableRow[] {
  if (!Array.isArray(value)) return [];
  const columns = field.table!.columns;
  return (value as TableRow[])
    .map((row) => {
      const trimmed = Object.fromEntries(columns.map((c) => [c.name, (row[c.name] ?? '').trim()]));
      for (const c of columns) if (!columnShown(c, trimmed)) trimmed[c.name] = '';
      return trimmed;
    })
    .filter((row) => !!field.table!.countFrom || columns.some((c) => row[c.name]));
}

/** Between `minRows` (at least 1) and `maxRows`. An empty or invalid count keeps the rows. */
export function resizeRows(field: Field, rows: TableRow[], count: InputValue): TableRow[] {
  const table = field.table!;
  const n = Number(typeof count === 'string' ? count.trim() : NaN);
  if (typeof count !== 'string' || count.trim() === '' || !Number.isInteger(n)) return rows;
  const target = Math.min(Math.max(n, table.minRows, 1), table.maxRows ?? n);
  const next = rows.slice(0, target);
  while (next.length < target) next.push(emptyRow(field));
  return next;
}

function computedDefault(
  field: Field,
  inputs: Inputs,
  data: Record<string, unknown> = {},
): string | undefined {
  const entry = field.defaultWhen?.find((d) => holds(d.when, { inputs, data }));
  if (!entry) return undefined;
  if (entry.from === undefined) return entry.value;
  const source = inputs[entry.from] ?? data[entry.from];
  return typeof source === 'string' ? source : source == null ? '' : String(source);
}

/** Also clears cascading children, follows computed defaults and resizes `countFrom` tables. */
export function applyChange(
  definition: FormDefinition,
  inputs: Inputs,
  name: string,
  value: InputValue,
): Inputs {
  const next: Inputs = { ...inputs, [name]: value };
  // Clears the children, and theirs.
  if (inputs[name] !== value) {
    const changed = [name];
    for (const f of definition.fields) {
      const parent = f.source?.parent?.field;
      if (parent && changed.includes(parent) && next[f.name] !== '') {
        next[f.name] = '';
        changed.push(f.name);
      } else if (parent && changed.includes(parent)) {
        changed.push(f.name);
      }
    }
  }
  // A name from the former registry means nothing in the new one.
  if (inputs[name] !== value) {
    const cleared = [name];
    for (const f of definition.fields) {
      if (!f.sourceWhen || f.name === name) continue;
      const before = activeSource(f, { inputs, data: {} })?.registry;
      const after = activeSource(f, { inputs: next, data: {} })?.registry;
      if (before !== after && next[f.name] !== '') {
        next[f.name] = '';
        cleared.push(f.name);
      }
    }
    for (const f of definition.fields) {
      const parent = f.source?.parent?.field;
      if (parent && cleared.includes(parent) && parent !== name && next[f.name] !== '') {
        next[f.name] = '';
        cleared.push(f.name);
      }
    }
  }
  for (const f of definition.fields) {
    if (!f.defaultWhen || f.name === name) continue;
    const before = computedDefault(f, inputs);
    const after = computedDefault(f, next);
    const cell = typeof next[f.name] === 'string' ? (next[f.name] as string) : '';
    if (after !== undefined && after !== before && (cell === (before ?? '') || cell === '')) {
      next[f.name] = after;
    }
  }
  for (const f of definition.fields) {
    const count = f.table?.countFrom;
    if (count && (count === name || next[count] !== inputs[count])) {
      const rows = Array.isArray(next[f.name]) ? (next[f.name] as TableRow[]) : [];
      next[f.name] = resizeRows(f, rows, next[count]);
    }
  }
  return derivedCells(definition, inputs, next);
}

/** Numbers as numbers, null when empty; everything else as text. */
export type SentRow = Record<string, string | number | null>;

/** The rows as they are sent; `orderColumn` adds the position. */
export function cleanedRows(field: Field, value: InputValue): SentRow[] {
  const table = field.table!;
  return trimmedRows(field, value).map((row, i) => {
    const sent: SentRow = table.orderColumn ? { [table.orderColumn]: i + 1 } : {};
    for (const c of table.columns) {
      const raw = row[c.name];
      sent[c.name] = c.type === 'number' ? (raw === '' ? null : Number(raw)) : raw;
    }
    return sent;
  });
}

export function cellBroken(column: Column, raw: string, now?: Date): boolean {
  switch (column.type) {
    case 'number': {
      const n = Number(raw);
      if (!Number.isFinite(n) || (!column.decimal && !Number.isInteger(n))) return true;
      return n < (column.min ?? -Infinity) || n > (column.max ?? Infinity);
    }
    case 'date':
      return !isIsoDate(raw) || (!!column.notAfterToday && raw > today(now));
    case 'time':
      return !TIME24.test(raw);
    case 'radio':
    case 'select':
      return !column.options!.some((o) => o.value === raw);
    default:
      return !!column.format && !COLUMN_RULES[column.format].test(raw);
  }
}

export function withSuffix(value: string, suffix: string): string {
  if (!value) return value;
  const escaped = suffix.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  return new RegExp(`(^|\\s)${escaped}($|\\s)`, 'iu').test(value) ? value : `${value} ${suffix}`;
}

/** Empty rows are dropped. */
export function cleanedContacts(value: InputValue): Contact[] {
  if (!Array.isArray(value)) return [];
  return value
    .map((c) => ({ name: c.name.trim(), email: c.email.trim() }))
    .filter((c) => c.name || c.email);
}

function textOf(value: InputValue): string {
  return typeof value === 'string' ? value.trim() : '';
}

/** The first rule the field breaks. */
function check(field: Field, inputs: Inputs, now?: Date): FormError | null {
  const value = inputs[field.name];
  switch (field.type) {
    case 'contacts': {
      const c = field.contacts!;
      const rows = cleanedContacts(value);
      for (const row of rows) {
        if (!row.name) return { key: c.nameMessage };
        if (!EMAIL.test(row.email)) return { key: c.emailMessage, values: { name: row.name } };
      }
      const emails = rows.map((r) => r.email.toLowerCase());
      const duplicate = emails.find((e, i) => emails.indexOf(e) !== i);
      if (duplicate) return { key: c.duplicateMessage, values: { email: duplicate } };
      if (c.notField) {
        const own = textOf(inputs[c.notField.field]).toLowerCase();
        if (own && emails.includes(own)) return { key: c.notField.message };
      }
      return null;
    }
    case 'file': {
      const upload = value as UploadValue | null;
      if (field.requiredMessage && !(upload && (upload.pendingKey || upload.attachmentId))) {
        return { key: field.requiredMessage };
      }
      return null;
    }
    case 'number': {
      const raw = textOf(value);
      if (!raw) return field.requiredMessage ? { key: field.requiredMessage } : null;
      const n = Number(raw);
      const whole = field.decimal || Number.isInteger(n);
      const inRange =
        Number.isFinite(n) && n >= (field.min ?? -Infinity) && n <= (field.max ?? Infinity);
      if (field.rangeMessage && !(whole && inRange)) return { key: field.rangeMessage };
      return null;
    }
    case 'rows': {
      const table = field.table!;
      const rows = trimmedRows(field, value);
      if (rows.length === 0) return { key: table.requiredMessage };
      for (const row of rows) {
        const shownColumns = table.columns.filter((c) => columnShown(c, row));
        if (shownColumns.some((c) => !c.optional && !row[c.name])) {
          return { key: table.incompleteMessage };
        }
        const broken = shownColumns.find((c) => row[c.name] && cellBroken(c, row[c.name], now));
        if (broken) return { key: broken.rangeMessage ?? table.formatMessage, values: row };
      }
      for (let i = 1; i < rows.length; i++) {
        const [prev, row] = [rows[i - 1], rows[i]];
        for (const c of table.columns) {
          const rule = c.notBeforePrevious;
          if (!rule || !columnShown(c, row) || !columnShown(c, prev)) continue;
          if (!row[c.name] || !prev[c.name]) continue;
          if (rule.sameAs && row[rule.sameAs] !== prev[rule.sameAs]) continue;
          if (row[c.name] < prev[c.name]) {
            return { key: rule.message, values: { index: String(i + 1), previous: String(i) } };
          }
        }
      }
      return null;
    }
    case 'date': {
      const raw = textOf(value);
      if (!raw) return field.requiredMessage ? { key: field.requiredMessage } : null;
      const wrong = !isIsoDate(raw) || (!!field.notAfterToday && raw > today(now));
      return wrong
        ? { key: field.rangeMessage ?? field.requiredMessage ?? 'common:schemaForm.invalidDate' }
        : null;
    }
    case 'time': {
      const raw = textOf(value);
      if (!raw) return field.requiredMessage ? { key: field.requiredMessage } : null;
      return TIME24.test(raw)
        ? null
        : { key: field.rangeMessage ?? field.requiredMessage ?? 'common:schemaForm.invalidTime' };
    }
    case 'checkbox':
      return field.requiredMessage && value !== 'true' ? { key: field.requiredMessage } : null;
    case 'radio':
      // Only a radio whose default is "" can be empty.
      return field.requiredMessage && !textOf(value) ? { key: field.requiredMessage } : null;
    case 'email': {
      const raw = textOf(value);
      if (field.requiredWhenListed) {
        const listed = cleanedContacts(inputs[field.requiredWhenListed.field]).length > 0;
        if (listed && !EMAIL.test(raw)) return { key: field.requiredWhenListed.message };
      }
      if (!raw) return field.requiredMessage ? { key: field.requiredMessage } : null;
      if (field.emailMessage && !EMAIL.test(raw)) return { key: field.emailMessage };
      return null;
    }
    default: {
      const raw = textOf(value);
      const final = field.suffix ? withSuffix(raw, field.suffix) : raw;
      if (!final && field.requiredMessage) return { key: field.requiredMessage };
      return null;
    }
  }
}

function itemCount(field: Field, value: InputValue): number {
  return field.type === 'rows' ? cleanedRows(field, value).length : cleanedContacts(value).length;
}

/** The rule's `when` already holds. */
function rulePasses(rule: Rule, field: Field, value: InputValue): boolean {
  if (rule.maxItems !== undefined) return itemCount(field, value) <= rule.maxItems;
  const raw = textOf(value);
  if (rule.required) {
    return Array.isArray(value) ? itemCount(field, value) > 0 : raw !== '';
  }
  if (rule.in) return rule.in.includes(raw);
  return !rule.notIn!.includes(raw);
}

/** Its own checks first, then the `rules` of the form. */
export function fieldError(
  definition: FormDefinition,
  field: Field,
  state: FormState & { inputs: Inputs },
): FormError | null {
  const own = check(field, state.inputs, state.now);
  if (own) return own;
  const broken = definition.rules.find(
    (r) =>
      r.field === field.name &&
      holds(r.when, state) &&
      !rulePasses(r, field, state.inputs[field.name] ?? null),
  );
  return broken ? { key: broken.message } : null;
}

/** These are the ones the form checks. */
function completedFields(definition: FormDefinition): Set<string> {
  return new Set(
    definition.actions.flatMap((a) =>
      Object.values(a.complete).flatMap((c) => ('field' in c ? [c.field] : [])),
    ),
  );
}

/** For "Next": the same checks as on completing. */
export function sectionErrors(
  definition: FormDefinition,
  sectionId: string,
  inputs: Inputs,
  data: Record<string, unknown> = {},
  now?: Date,
): FieldError[] {
  const section = definition.layout?.sections.find((s) => s.id === sectionId);
  if (!section) return [];
  const state = { inputs, data, now };
  const used = completedFields(definition);
  const errors: FieldError[] = [];
  for (const field of definition.fields) {
    if (!section.fields.includes(field.name) || !used.has(field.name)) continue;
    if (!fieldShown(field, state)) continue;
    const error = fieldError(definition, field, state);
    if (error) errors.push({ field: field.name, ...error });
  }
  return errors;
}

/** Empty, for the type of its variable. */
function emptyValue(type: string): string | boolean | null {
  if (type === 'String') return '';
  if (type === 'Boolean') return false;
  if (type === 'Json') return null;
  return null;
}

/**
 * The variables to complete with, or every refused field at once. A hidden field is not checked and
 * completes as empty.
 */
export function completion(
  definition: FormDefinition,
  action: Action,
  inputs: Inputs,
  data: Record<string, unknown> = {},
  now?: Date,
): { variables: CamundaVariables } | { errors: FieldError[] } {
  const state = { inputs, data, now };
  const used = new Set(
    Object.values(action.complete).flatMap((c) => ('field' in c ? [c.field] : [])),
  );
  const errors: FieldError[] = [];
  for (const field of definition.fields) {
    if (!used.has(field.name) || !fieldShown(field, state)) continue;
    const error = fieldError(definition, field, state);
    if (error) errors.push({ field: field.name, ...error });
  }
  if (errors.length > 0) return { errors };
  const variables: CamundaVariables = {};
  for (const [name, entry] of Object.entries(action.complete)) {
    if (!('field' in entry)) {
      variables[name] = { value: entry.value, type: entry.type };
      continue;
    }
    const field = definition.fields.find((f) => f.name === entry.field)!;
    const value = inputs[entry.field];
    if (!fieldShown(field, state)) {
      variables[name] = {
        value: field.type === 'rows' || field.type === 'contacts' ? '[]' : emptyValue(entry.type),
        type: entry.type,
      };
      continue;
    }
    if (field.type === 'contacts') {
      variables[name] = { value: JSON.stringify(cleanedContacts(value)), type: 'Json' };
    } else if (field.type === 'rows') {
      variables[name] = { value: JSON.stringify(cleanedRows(field, value)), type: 'Json' };
    } else if (field.type === 'checkbox') {
      variables[name] = { value: value === 'true', type: entry.type };
    } else if (field.suffix) {
      variables[name] = { value: withSuffix(textOf(value), field.suffix), type: entry.type };
    } else if (field.type === 'file') {
      const upload = value as UploadValue | null;
      variables[name] = {
        value: upload?.pendingKey
          ? JSON.stringify({
              pendingKey: upload.pendingKey,
              filename: upload.filename,
              contentType: upload.contentType,
            })
          : null,
        type: 'Json',
      };
    } else {
      variables[name] = { value: convert(textOf(value), entry.type), type: entry.type };
    }
  }
  return { variables };
}

/**
 * Unchecked, since a draft may be incomplete. An emptied field is sent as empty to replace the old
 * value; uploads only on completion.
 */
export function draftVariables(
  definition: FormDefinition,
  inputs: Inputs,
  data: Record<string, unknown> = {},
): CamundaVariables {
  const action = definition.actions.find((a) => a.kind !== 'print' && a.complete);
  const variables: CamundaVariables = {};
  if (!action) return variables;
  const state = { inputs, data };
  for (const [name, entry] of Object.entries(action.complete)) {
    if (!('field' in entry)) continue;
    const field = definition.fields.find((f) => f.name === entry.field);
    if (!field || field.type === 'file' || !fieldShown(field, state)) continue;
    const value = inputs[entry.field];
    if (field.type === 'rows') {
      variables[name] = { value: JSON.stringify(cleanedRows(field, value)), type: 'Json' };
    } else if (field.type === 'contacts') {
      variables[name] = { value: JSON.stringify(cleanedContacts(value)), type: 'Json' };
    } else if (field.type === 'checkbox') {
      variables[name] = { value: value === 'true', type: entry.type };
    } else {
      variables[name] = { value: convert(textOf(value), entry.type), type: entry.type };
    }
  }
  return variables;
}

function convert(raw: string, type: string): string | number | boolean | null {
  if (type === 'String') return raw;
  if (raw === '') return null;
  if (type === 'Boolean') return raw === 'true';
  const n = Number(raw);
  return Number.isFinite(n) ? n : null;
}
