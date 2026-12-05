import type { CamundaVariables } from '../../api/camundaClient';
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

/** One co-owner or co-founder row as the form edits it. */
export interface Contact {
  name: string;
  email: string;
}

/** An upload as `FileUpload` reports it: fresh (pendingKey) or kept from an earlier round. */
export interface UploadValue {
  pendingKey?: string;
  attachmentId?: string;
  filename: string;
  contentType: string;
  size: number;
}

/** One row of a `rows` field, column name to text. */
export type TableRow = Record<string, string>;

/** What a field holds while the form is edited. */
export type InputValue = string | Contact[] | TableRow[] | UploadValue | null;

export type Inputs = Record<string, InputValue>;

/** A refused submission: the message key and its interpolation values. */
export interface FormError {
  key: string;
  values?: Record<string, string>;
}

/** A refused field: which field, and the first rule it breaks. */
export interface FieldError extends FormError {
  field: string;
}

/** Same rule as the engine's shared `email` definition (schemas/core-v1.json). */
const EMAIL = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

/** Column formats, the same rules as the engine's shared definitions (schemas/core-v1.json). */
const COLUMN_RULES: Record<string, RegExp> = {
  personalCodeEE: /^[0-9]{11}$/,
};

/** The engine's `time24` (00:00 to 23:59). */
const TIME24 = /^([01][0-9]|2[0-3]):[0-5][0-9]$/;

/** The engine's `isoDate`: `YYYY-MM-DD` with a real month and day. */
export function isIsoDate(value: string): boolean {
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(value);
  if (!m) return false;
  const [y, mo, d] = [Number(m[1]), Number(m[2]), Number(m[3])];
  if (mo < 1 || mo > 12 || d < 1) return false;
  const days = new Date(Date.UTC(y, mo, 0)).getUTCDate();
  return d <= days;
}

/** Today on this device as `YYYY-MM-DD` (local, never through UTC). */
export function today(now: Date = new Date()): string {
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())}`;
}

/** A new row: every column at its default, else empty. */
export function emptyRow(field: Field): TableRow {
  return Object.fromEntries(field.table!.columns.map((c) => [c.name, c.default ?? '']));
}

/** Whether a column is shown in a row (its `when` on the row's other columns). */
export function columnShown(column: Column, row: TableRow): boolean {
  return evaluate(column.when, { inputs: {}, data: {}, row });
}

/**
 * Starting values of every input field, from the process variables. A file
 * field starts with the earlier round's upload when its attachment variable is
 * set (`existingName` names it), so a resubmission need not upload again.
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
  // Computed defaults from the starting values, for variables not set yet.
  for (const f of definition.fields) {
    if (!f.defaultWhen || present(data[f.name])) continue;
    const value = computedDefault(f, inputs, data);
    if (value !== undefined) inputs[f.name] = value;
  }
  // A countFrom table follows its count field's starting value.
  for (const f of definition.fields) {
    if (f.table?.countFrom) {
      inputs[f.name] = resizeRows(f, inputs[f.name] as TableRow[], inputs[f.table.countFrom]);
    }
  }
  return derivedCells(definition, null, inputs);
}

/** The value a `fillFrom` column takes from the form: the first source whose `when` holds. */
function fillValue(column: Column, inputs: Inputs): string {
  const source = column.fillFrom!.find((s) => holds(s.when, { inputs, data: {} }));
  const value = source ? inputs[source.field] : '';
  return typeof value === 'string' ? value.trim() : '';
}

/**
 * Cells derived from other values (3.5): a `fillFrom` column's first row
 * follows its source field, and a `followFirst` column's later rows follow the
 * first row, each only while the cell is empty or still holds the value it was
 * given before (the user's own text stays). A `lockFirst` cell always follows.
 * `before` is null when the form starts: then only empty cells are filled.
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

/** Table rows trimmed, hidden columns blanked, with fully empty rows dropped. */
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

/**
 * The rows of a `countFrom` table resized to the count field's value (kept
 * between minRows (at least 1) and maxRows): rows past the count go, missing
 * ones are added at the column defaults. An empty or invalid count keeps the rows.
 */
export function resizeRows(field: Field, rows: TableRow[], count: InputValue): TableRow[] {
  const table = field.table!;
  const n = Number(typeof count === 'string' ? count.trim() : NaN);
  if (typeof count !== 'string' || count.trim() === '' || !Number.isInteger(n)) return rows;
  const target = Math.min(Math.max(n, table.minRows, 1), table.maxRows ?? n);
  const next = rows.slice(0, target);
  while (next.length < target) next.push(emptyRow(field));
  return next;
}

/** The value of a field's first `defaultWhen` entry that holds, if any. */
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

/**
 * A change to one field: cascading children cleared, computed defaults
 * followed, and every `countFrom` table whose count changed resized.
 */
export function applyChange(
  definition: FormDefinition,
  inputs: Inputs,
  name: string,
  value: InputValue,
): Inputs {
  const next: Inputs = { ...inputs, [name]: value };
  // A new choice in a cascading parent clears its children, and theirs.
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
  // A select that now reads another registry holds a name from the old one: cleared, with its children.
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

/** A sent row's value: numbers as numbers (empty = null), everything else as text. */
export type SentRow = Record<string, string | number | null>;

/**
 * Table rows as sent: trimmed, fully empty rows dropped, `number` columns as
 * numbers (null when empty) and, with an `orderColumn`, each row's position.
 * Text-only tables send exactly the trimmed text, as before 3.3.
 */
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

/** Whether a filled, shown cell breaks its column's type or format. */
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

/** A text with its suffix word appended unless it already contains it. */
export function withSuffix(value: string, suffix: string): string {
  if (!value) return value;
  const escaped = suffix.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  return new RegExp(`(^|\\s)${escaped}($|\\s)`, 'iu').test(value) ? value : `${value} ${suffix}`;
}

/** Contact rows trimmed, with fully empty rows dropped. */
export function cleanedContacts(value: InputValue): Contact[] {
  if (!Array.isArray(value)) return [];
  return value
    .map((c) => ({ name: c.name.trim(), email: c.email.trim() }))
    .filter((c) => c.name || c.email);
}

function textOf(value: InputValue): string {
  return typeof value === 'string' ? value.trim() : '';
}

/** The first rule a field breaks, checked the way the former TSX forms checked them. */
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
      // A date or time not before the previous row's (3.5).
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
      // A radio starts at a choice unless its default is "" (3.3): then it may need one.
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

/** The number of entries a list field holds once cleaned. */
function itemCount(field: Field, value: InputValue): number {
  return field.type === 'rows' ? cleanedRows(field, value).length : cleanedContacts(value).length;
}

/** Whether a field's value passes a rule (the rule's `when` already holds). */
function rulePasses(rule: Rule, field: Field, value: InputValue): boolean {
  if (rule.maxItems !== undefined) return itemCount(field, value) <= rule.maxItems;
  const raw = textOf(value);
  if (rule.required) {
    return Array.isArray(value) ? itemCount(field, value) > 0 : raw !== '';
  }
  if (rule.in) return rule.in.includes(raw);
  return !rule.notIn!.includes(raw);
}

/** The first rule a shown field breaks: its own checks, then the form's `rules` on it. */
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

/** The fields any completing action sends, the ones the form checks. */
function completedFields(definition: FormDefinition): Set<string> {
  return new Set(
    definition.actions.flatMap((a) =>
      Object.values(a.complete).flatMap((c) => ('field' in c ? [c.field] : [])),
    ),
  );
}

/**
 * The errors of one layout section's shown fields, for "Next" in a tabbed
 * form: each with the first rule it breaks, the same checks as completing.
 */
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

/** The value a hidden field completes with: empty for its variable type. */
function emptyValue(type: string): string | boolean | null {
  if (type === 'String') return '';
  if (type === 'Boolean') return false;
  if (type === 'Json') return null;
  return null;
}

/**
 * The typed variables an action completes the task with, or every field that
 * needs attention, each with the first rule it breaks, so the form can mark
 * them all at once. Only the fields the action completes with are checked, in
 * the order the definition lists them; the engine checks the values again
 * against the form's value schema. A field hidden by its `when` is not checked
 * and completes as empty. `data` (the task's variables) feeds conditions on
 * variables; `now` the date checks.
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
 * What the form holds so far, as typed variables for a task draft: the first
 * completing action's shown fields, unchecked (a draft may be incomplete), an
 * emptied field as empty so the draft no longer holds its old value. Uploads
 * are left out: they are only sent on completion.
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
