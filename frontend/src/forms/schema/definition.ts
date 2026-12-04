/**
 * Form definition format v1: what the service builder emits from a
 * `forms/<id>.md` spec with `Renderer: schema`, and what {@link SchemaForm}
 * draws. Part of the platform API: a pack holds these JSON files instead of
 * React code, so a core update cannot break a customer's form.
 *
 * Texts are i18n keys in the definition's own namespace (`i18n`), so `en` and
 * `ar` stay in the locale files. The parser below is strict on purpose: a
 * definition outside this shape is refused as a whole instead of half-drawn.
 * New elements are added as optional keys, so every older definition stays
 * valid (the format stays v1).
 */
import {
  columnsOf,
  evaluate,
  fieldsOf,
  InvalidCondition,
  parseWhen,
  type Sources,
  type When,
} from './conditions';

export type { When } from './conditions';

export interface FormDefinition {
  version: 1;
  /** Form id = the BPMN formKey without `react:`. */
  form: string;
  /** BPMN process id the form belongs to. */
  process: string;
  /** i18n namespace holding every key below. */
  i18n: string;
  intro: { edit: string; readOnly: string; resubmission?: string };
  /**
   * The variable whose value marks a resubmission (a send-back reason): while
   * it is set and the task is open, the resubmission intro, the banner and the
   * actions' `resubmitLabel` are used.
   */
  resubmittedWhen?: string;
  /** Warning banner on a resubmission: a title and the variable's text. */
  banner?: { title: string; variable: string };
  summary: SummaryItem[];
  fields: Field[];
  notices: Notice[];
  actions: Action[];
  /**
   * Cross-field checks the form runs before completing (3.3): while `when`
   * holds, `field` must be in / not in the values, be filled, or (a list)
   * have at most `maxItems` entries; otherwise `message` marks the field. Each
   * has a matching engine `if` on the same field (pack test).
   */
  rules: Rule[];
  /**
   * Optional layout (3.3): the fields grouped into tabs (one shown at a time,
   * "Next" checks the current one) or sections (one page with headings).
   * Every field except those revealed by an action sits in exactly one section.
   */
  layout?: Layout;
  /**
   * Required fields show an asterisk after their label (3.5, opt-in): fields
   * with a `requiredMessage`, radios, and the non-optional columns of a row tab.
   */
  markRequired?: true;
  /**
   * Where every field's hint (help text) sits (opt-in): `below` the
   * input, options or list, in the small muted font; default under the label.
   */
  hints?: 'below';
  /**
   * How toned notices look (opt-in): `text` draws them as coloured text
   * only (info blue, warning amber, danger red, success green; no box).
   */
  noticeStyle?: 'text';
  /**
   * A printable document the print action prints instead of the form:
   * a header, numbered sections of cells filled with the form's current
   * values, signature lines and a footer, e.g. a declaration the applicants
   * sign before the application is submitted.
   */
  printDocument?: PrintDocument;
  /**
   * The closing actions (completing and print) appear only once every field
   * passes the checks a completing action runs (COL-59, opt-in).
   */
  actionsWhenComplete?: true;
  /**
   * With actionsWhenComplete: the form's own status lines, while required
   * fields are empty and once the form is complete (default: core texts).
   */
  completeness?: { incomplete: string; complete: string };
}

/** One cell of a print document row; `span` is its width in a four-column grid. */
export type PrintCell = { span: number; rowSpan?: number } & (
  | { kind: 'value'; name: string; caption?: string }
  | {
      kind: 'choice';
      name: string;
      caption?: string;
      lead?: string;
      /** The choices: only the chosen one is printed, all as ☐ while none is; by default the radio field's own options. */
      options: { value: string; label: string }[];
    }
  | { kind: 'text'; text: string }
  | { kind: 'signature'; caption: string }
  | { kind: 'stamp'; caption: string }
  | { kind: 'today'; caption: string }
  | {
      kind: 'table';
      name: string;
      numbered: boolean;
      columns: { column: string; caption: string; options?: { value: string; label: string }[] }[];
    }
);

export interface PrintDocument {
  header: {
    lines: string[];
    title: string;
    subtitle?: string;
    legal?: string;
    note?: string;
    /** Images under /content/images/: the issuer's logo on the left, an emblem over the lines. */
    logoLeft?: string;
    logoCenter?: string;
    /** A short mark at the top right, e.g. "PROTOTYPE · not legally valid". */
    mark?: string;
  };
  sections: { title: string; hint?: string; rows: { label?: string; cells: PrintCell[] }[] }[];
  footer: string[];
}

export interface Section {
  id: string;
  title: string;
  /** A title of its own while a condition holds (the first that holds), e.g. Entry / Entries. */
  titleWhen?: { when: When; title: string }[];
  fields: string[];
  /** The whole section (tab) is shown only while this holds; its fields hide with it. */
  when?: When;
  /**
   * Column layout: lines of one to three fields drawn side by side in
   * equal columns (one column on a phone). Every field of the section sits in
   * exactly one line, in section order.
   */
  lines?: string[][];
}

export interface Layout {
  type: 'tabs' | 'sections';
  sections: Section[];
}

export interface Rule {
  when: When;
  field: string;
  in?: string[];
  notIn?: string[];
  required?: true;
  maxItems?: number;
  message: string;
}

/** When an element is shown: always, only on a finished case, or only while the task is open. */
export type Show = 'always' | 'readOnly' | 'editing';

/** How a value is displayed. `currencyWhole` drops the cents. */
export type Format = 'text' | 'number' | 'currency' | 'currencyWhole' | 'decision';

/**
 * A read-only `label: value` row above the fields. Besides a plain variable
 * (`format`), a row can be:
 * - `template`: one text key interpolating several variables, e.g. a name and an age;
 * - `options`: a coded value shown as the text key mapped to it, e.g. `citizen`;
 * - `item`: a list variable shown as a bulleted list, each entry through a text
 *   key that interpolates the entry's own properties.
 */
export interface SummaryItem {
  label: string;
  /** The variable shown; for a template row, the first of `variables`. */
  variable: string;
  format: Format;
  show: Show;
  template?: { key: string; variables: string[] };
  options?: Record<string, string>;
  item?: string;
  /**
   * With `item`: coded entry properties shown as text keys before they are
   * interpolated, e.g. `{sex: {female: key}}` (an entry's `female` reads as
   * that key's text in the current language).
   */
  itemOptions?: Record<string, Record<string, string>>;
  /** `plain` (3.5): the list without bullets; default `bullets`. */
  listStyle?: 'plain';
  /** Shown only while this holds (3.3). */
  when?: When;
}

export type FieldType =
  | 'display'
  | 'text'
  | 'textarea'
  | 'number'
  | 'email'
  | 'select'
  | 'file'
  | 'contacts'
  | 'radio'
  | 'rows'
  | 'date'
  | 'time'
  | 'checkbox';

/** Input types of a `rows` column (3.3); `text` unless stated. */
export const COLUMN_TYPES = ['text', 'number', 'radio', 'select', 'date', 'time'] as const;
export type ColumnType = (typeof COLUMN_TYPES)[number];

/** One column of a `rows` field. */
export interface Column {
  name: string;
  /** Input type (3.3); a column without one is a text column, as before. */
  type: ColumnType;
  /** Label above the input (3.3); a column needs a label or a placeholder. */
  label?: string;
  placeholder?: string;
  format?: ColumnFormat;
  maxLength?: number;
  /** Exactly this many characters; underscores show the missing ones. */
  fixedLength?: number;
  /** `radio` / `select`: the choices. */
  options?: { value: string; label: string }[];
  /** `number`: the range; `decimal` accepts fractions. */
  min?: number;
  max?: number;
  decimal?: true;
  /** `date`: not after today on this device. */
  notAfterToday?: true;
  /** Starting value of a new row. */
  default?: string;
  /** May stay empty (3.3); every other shown column must be filled. */
  optional?: true;
  /** Shown only while this holds for the row (`{column, …}`); hidden = sent empty (3.3). */
  when?: When;
  /** Message for a value out of range, instead of the table's `formatMessage`: `number` (3.5), `date` / `time`. */
  rangeMessage?: string;
  /**
   * The first row's value follows the first of these form fields whose `when`
   * holds (3.5), while the user has not typed over it; e.g. a surname from a parent.
   */
  fillFrom?: { field: string; when?: When }[];
  /** With `fillFrom`: the first row's cell always holds the filled value and is disabled (3.5). */
  lockFirst?: true;
  /** Rows after the first take the first row's value while they still hold its previous one (3.5). */
  followFirst?: true;
  /**
   * Not earlier than the same column of the previous row (3.5); with `sameAs`
   * only while that column is equal in both rows (a time on the same date).
   * `message` interpolates `{{index}}` (this row) and `{{previous}}`.
   */
  notBeforePrevious?: { message: string; sameAs?: string };
}

/** The parent of a cascading `select`; `registry` and `parentValue` come from the parent. */
export interface SourceParent {
  field: string;
  property: string;
  match: string;
  registry: string;
  parentValue: string;
}

/** A box inside a row tab while its `when` holds for that row (3.5). */
export interface RowNotice {
  text: string;
  tone: Tone;
  when: When;
}

/** Value checks a `rows` column can apply; the same rules as the engine's shared definitions. */
export const COLUMN_FORMATS = ['personalCodeEE'] as const;
export type ColumnFormat = (typeof COLUMN_FORMATS)[number];

/** A `select`'s options source. */
export type FieldSource = NonNullable<Field['source']>;

/** A field. `display` shows a variable; every other type takes input. */
export interface Field {
  name: string;
  label: string;
  /**
   * Shown only while this holds (3.3). A hidden field is not checked and
   * completes as empty (`""`, null, false or an empty list).
   */
  when?: When;
  /** Set by the parser from the layout: the condition of the field's section (3.3). */
  sectionWhen?: When;
  /** Another label while a condition holds; the first match wins (3.3). */
  labelWhen?: { when: When; label: string }[];
  type: FieldType;
  format: Format;
  /** A hint line under the label. */
  hint?: string;
  placeholder?: string;
  rows?: number;
  /** Filled from the signed-in account: shown disabled with a "from your account" hint. */
  identity?: boolean;
  min?: number;
  max?: number;
  /** `date`: `max: "today"` in the definition, the date may not lie after today on this device (3.3). */
  notAfterToday?: true;
  /** `number`: accept fractions; without it the value must be a whole number. */
  decimal?: boolean;
  /** `number`: the input's step. */
  step?: number;
  /** Starting value when the variable is not set yet (`text`, `number`, `radio`). */
  default?: string;
  /**
   * Computed default: the value of the first entry whose `when` holds.
   * The field starts at it (unless its variable is set) and follows it while
   * it is empty or still holds the previous computed value; the user may type
   * over it. Declarative only: a fixed text per condition, or `from` another
   * input field whose value it takes (a text field following an earlier one).
   */
  defaultWhen?: { when: When; value?: string; from?: string }[];
  /** `text`: a word appended on submit when the value does not contain it, e.g. `OÜ`. */
  suffix?: string;
  /**
   * `text`: the value has exactly this many characters; the input shows an
   * underscore for each one still missing.
   */
  fixedLength?: number;
  /** Shown only after the action with this id was pressed (a two-step action). */
  revealedBy?: string;
  /** Message when the field is empty on submit; absent = optional. */
  requiredMessage?: string;
  /** `number`: message when the value is below min, above max, or (unless decimal) not whole. */
  rangeMessage?: string;
  /** `email`: message when a non-empty value is no email address. */
  emailMessage?: string;
  /** `email`: required (and valid) as soon as this contacts field has a row. */
  requiredWhenListed?: { field: string; message: string };
  /**
   * `select`: another registry in place of `source.registry` while a condition holds (the
   * first entry that does); the rest of `source` stays. Changing the registry clears the field.
   */
  sourceWhen?: { when: When; source: FieldSource }[];
  /** `select`: options read from a backend registry. */
  source?: {
    registry: string;
    value: string;
    /** Text key interpolating the entry's properties. */
    label: string;
    /** Formats applied to entry properties before interpolation. */
    formats: Record<string, Format>;
    /** Message when the registry cannot be read (`{{message}}`). */
    error: string;
    /**
     * Cascading choice: only the entries whose `property` equals the
     * `match` property of the entry chosen in the parent select `field` (by
     * default the parent's own `value` property). No parent choice, no
     * options; a new parent choice clears this field (and its own children).
     * `registry` and `value` are the parent's, filled in by the parser.
     */
    parent?: SourceParent;
    /**
     * Picks the entry by itself while exactly one is offered and the field is
     * empty; the user may still choose another. For a value fixed by its parent.
     */
    pickSingle?: true;
  };
  /** `file`: one upload. */
  file?: {
    /**
     * An applicant upload category of the pack (`backend/documents.json`); the backend refuses any
     * other, and the pack tests check it.
     */
    category: string;
    accept: string;
    maxBytes: number;
    dropLabel: string;
    /** Variable holding the attachment id of an earlier round's upload. */
    existingVariable: string;
    /** Text key naming that earlier upload. */
    existingFilename: string;
  };
  /** `contacts`: repeating `{name, email}` rows (co-owners, co-founders). */
  contacts?: {
    /** Legend text key; `{{count}}` is the number of rows. */
    legend: string;
    namePlaceholder: string;
    emailPlaceholder: string;
    add: string;
    /** Aria label of a row's remove button; `{{index}}` is the row number. */
    removeAria: string;
    nameMessage: string;
    /** `{{name}}` is the row's name. */
    emailMessage: string;
    /** `{{email}}` is the repeated address. */
    duplicateMessage: string;
    /** The rows must not repeat this email field's value. */
    notField?: { field: string; message: string };
  };
  /** `number`: drawn disabled (keeping its value) while this holds, e.g. a count fixed by a choice. */
  disabledWhen?: When;
  /** `radio`: one choice out of these, each with a label and an optional hint. */
  options?: { value: string; label: string; hint?: string }[];
  /** `rows`: repeating rows of text columns (board members). */
  table?: {
    legend: string;
    add: string;
    /** Aria label of a row's remove button; `{{index}}` is the row number. */
    removeAria: string;
    /** Rows always shown, even when empty; removing never goes below it. */
    minRows: number;
    columns: Column[];
    /** A property every sent row gets with its 1-based position (3.3), e.g. `order`. */
    orderColumn?: string;
    /** Title of one row, `{{index}}` is its number (3.3), e.g. "Entry 2". */
    itemTitle?: string;
    /** `tabs`: one tab per row with labelled inputs; `list` (default): one line per row (3.3). */
    display: 'list' | 'tabs';
    /** At most this many rows (3.3). */
    maxRows?: number;
    /**
     * A `number` field whose value sets the number of rows (3.3): rows are
     * added or removed as it changes, never by hand, and an empty row is not
     * dropped but refused as incomplete.
     */
    countFrom?: string;
    /** Message when every row is empty. */
    requiredMessage: string;
    /** Message when a row has an empty column. */
    incompleteMessage: string;
    /** Message when a column breaks its format; the row's values interpolate by column name. */
    formatMessage: string;
    /** The legend is for screen readers only (3.5). */
    legendHidden?: true;
    /** With a single row: no item title and no hint (3.5). */
    singleRowPlain?: true;
    /** Boxes inside a row tab while their `when` holds for that row (3.5). */
    rowNotices?: RowNotice[];
    /**
     * Row-tab layout (3.5): lines of columns, each line drawn as equal columns
     * side by side. Every column sits in exactly one line, in column order.
     */
    lines?: string[][];
    /**
     * A button between two adjacent columns of a line that swaps their values
     * (3.5); `label` is its accessible name.
     */
    swap?: { columns: [string, string]; label: string };
  };
}

/**
 * A hint line showing a variable's value next to a label, for example a
 * previous reason; or (3.3) a static `text` key. With a `tone` it is drawn as
 * an info or warning box; with `when` it shows only while that holds.
 */
export interface Notice {
  label?: string;
  variable?: string;
  text?: string;
  show: Show;
  when?: When;
  tone?: Tone;
  /** `afterActions` (3.5): drawn below the action buttons instead of above them. */
  placement?: 'afterActions';
}

export type VariableType = 'String' | 'Integer' | 'Double' | 'Boolean' | 'Json';

/** One variable an action completes the task with: a fixed value or a field's input. */
export type Completion =
  { value: string | number | boolean; type: VariableType } | { field: string; type: VariableType };

export interface Action {
  id: string;
  label: string;
  /** Label on a resubmission (see `resubmittedWhen`). */
  resubmitLabel?: string;
  style: 'primary' | 'danger' | 'default';
  workingLabel: string;
  /** Label of the second, confirming button when the action reveals fields. */
  confirmLabel?: string;
  /**
   * `print` (3.3): opens the browser's print view of the summary and the
   * fields in the current language; completes nothing, needs no `complete`
   * and also shows on a finished (read-only) task. Default: completes the task.
   */
  kind?: 'print';
  complete: Record<string, Completion>;
}

const ID = /^[a-z][a-z0-9-]{0,62}$/;
const NAME = /^[A-Za-z][A-Za-z0-9_]{0,62}$/;
const KEY = /^([a-z][a-z0-9-]*:)?[A-Za-z][A-Za-z0-9_.]{0,120}$/;
const SUFFIX = /^[\p{L}\p{N}.]{1,10}$/u;
const OPTION = /^[a-z0-9][a-z0-9-]{0,62}$/;
const OPTION_OR_EMPTY = /^([a-z0-9][a-z0-9-]{0,62})?$/;
const ACCEPT =
  /^(application\/pdf|image\/jpeg|image\/png)(,(application\/pdf|image\/jpeg|image\/png))*$/;
const SHOWS: Show[] = ['always', 'readOnly', 'editing'];
const FORMATS: Format[] = ['text', 'number', 'currency', 'currencyWhole', 'decision'];
const FIELD_TYPES: FieldType[] = [
  'display',
  'text',
  'textarea',
  'number',
  'email',
  'select',
  'file',
  'contacts',
  'radio',
  'rows',
  'date',
  'time',
  'checkbox',
];
/** Field types that hold no input: never completed, read by no condition or rule. */
const NO_INPUT: FieldType[] = ['display'];
const STYLES: Action['style'][] = ['primary', 'danger', 'default'];
const VARIABLE_TYPES: VariableType[] = ['String', 'Integer', 'Double', 'Boolean', 'Json'];
const MAX_UPLOAD = 25 * 1024 * 1024;
const TONES = ['info', 'warning', 'danger', 'success'] as const;
/** A notice's tone. */
export type Tone = (typeof TONES)[number];

/** Thrown for a definition outside format v1; the form is then not drawn at all. */
export class InvalidDefinition extends Error {}

function fail(message: string): never {
  throw new InvalidDefinition(message);
}

/** A `when`, refused as a definition fault when outside the shape. */
function condition(raw: unknown, what: string, sources: Sources = 'form'): When {
  try {
    return parseWhen(raw, what, sources);
  } catch (e) {
    if (e instanceof InvalidCondition) fail(e.message);
    throw e;
  }
}

function optionalCondition(raw: unknown, what: string): When | undefined {
  return raw === undefined ? undefined : condition(raw, what);
}

function record(value: unknown, what: string, allowed: string[]): Record<string, unknown> {
  if (typeof value !== 'object' || value === null || Array.isArray(value)) {
    fail(`${what} must be an object`);
  }
  const unknownKey = Object.keys(value).find((k) => !allowed.includes(k));
  if (unknownKey) fail(`${what} has an unknown key '${unknownKey}'`);
  return value as Record<string, unknown>;
}

/** A mapping whose keys are free (checked by the caller), not a fixed set. */
function mapping(value: unknown, what: string): Record<string, unknown> {
  if (typeof value !== 'object' || value === null || Array.isArray(value)) {
    fail(`${what} must be an object`);
  }
  return value as Record<string, unknown>;
}

function text(value: unknown, pattern: RegExp, what: string): string {
  if (typeof value !== 'string' || !pattern.test(value)) fail(`${what} is invalid`);
  return value;
}

function optionalText(value: unknown, pattern: RegExp, what: string): string | undefined {
  return value === undefined ? undefined : text(value, pattern, what);
}

function oneOf<T extends string>(
  value: unknown,
  allowed: readonly T[],
  fallback: T,
  what: string,
): T {
  if (value === undefined) return fallback;
  if (!allowed.includes(value as T)) fail(`${what} must be one of ${allowed.join(', ')}`);
  return value as T;
}

function integer(value: unknown, what: string, min: number, max: number): number {
  if (!Number.isInteger(value) || (value as number) < min || (value as number) > max) {
    fail(`${what} must be an integer from ${min} to ${max}`);
  }
  return value as number;
}

function list(value: unknown, what: string): unknown[] {
  if (value === undefined) return [];
  if (!Array.isArray(value)) fail(`${what} must be a list`);
  return value;
}

function nonEmptyList(value: unknown, what: string): unknown[] {
  const items = list(value, what);
  if (items.length === 0) fail(`${what} must not be empty`);
  return items;
}

function only(field: Record<string, unknown>, type: FieldType, keys: string[], what: string) {
  for (const key of keys) {
    if (field[key] !== undefined && field.type !== type) fail(`${what}.${key} needs type ${type}`);
  }
}

/** Checks a fetched definition against format v1 and fills in defaults. */
export function parseDefinition(raw: unknown, expectedForm: string): FormDefinition {
  const root = record(raw, 'definition', [
    '$comment',
    'version',
    'form',
    'process',
    'i18n',
    'intro',
    'resubmittedWhen',
    'banner',
    'summary',
    'fields',
    'notices',
    'actions',
    'rules',
    'layout',
    'markRequired',
    'hints',
    'noticeStyle',
    'printDocument',
    'actionsWhenComplete',
    'completeness',
  ]);
  if (root.version !== 1) fail('version must be 1');
  const form = text(root.form, ID, 'form');
  if (form !== expectedForm) fail(`definition is for '${form}', not '${expectedForm}'`);
  const intro = record(root.intro, 'intro', ['edit', 'readOnly', 'resubmission']);
  const resubmittedWhen = optionalText(root.resubmittedWhen, NAME, 'resubmittedWhen');
  let banner: FormDefinition['banner'];
  if (root.banner !== undefined) {
    const b = record(root.banner, 'banner', ['title', 'variable']);
    banner = {
      title: text(b.title, KEY, 'banner.title'),
      variable: text(b.variable, NAME, 'banner.variable'),
    };
  }
  if ((intro.resubmission !== undefined || banner) && !resubmittedWhen) {
    fail('a resubmission intro or banner needs resubmittedWhen');
  }

  const summary = list(root.summary, 'summary').map((item, i): SummaryItem => {
    const what = `summary[${i}]`;
    const s = record(item, what, [
      'label',
      'variable',
      'format',
      'show',
      'template',
      'variables',
      'options',
      'item',
      'itemOptions',
      'listStyle',
      'when',
    ]);
    const kinds = ['template', 'options', 'item'].filter((k) => s[k] !== undefined);
    if (kinds.length > 1) fail(`${what} may use only one of template, options, item`);
    if (s.itemOptions !== undefined && s.item === undefined)
      fail(`${what}.itemOptions needs an item`);
    const base = {
      label: text(s.label, KEY, `${what}.label`),
      format: oneOf(s.format, FORMATS, 'text', `${what}.format`),
      show: oneOf(s.show, SHOWS, 'always', `${what}.show`),
      ...(s.when !== undefined ? { when: condition(s.when, `${what}.when`) } : {}),
    };
    if (s.template !== undefined) {
      if (s.variable !== undefined) fail(`${what} with a template names its variables instead`);
      const variables = list(s.variables, `${what}.variables`).map((v, j) =>
        text(v, NAME, `${what}.variables[${j}]`),
      );
      if (variables.length === 0) fail(`${what}.variables must not be empty`);
      return {
        ...base,
        variable: variables[0],
        template: { key: text(s.template, KEY, `${what}.template`), variables },
      };
    }
    if (s.variables !== undefined) fail(`${what}.variables needs a template`);
    const variable = text(s.variable, NAME, `${what}.variable`);
    if (s.options !== undefined) {
      const options = mapping(s.options, `${what}.options`);
      const mapped: Record<string, string> = {};
      for (const [value, key] of Object.entries(options)) {
        mapped[text(value, ID, `${what}.options key`)] = text(key, KEY, `${what}.options.${value}`);
      }
      if (Object.keys(mapped).length === 0) fail(`${what}.options must not be empty`);
      return { ...base, variable, options: mapped };
    }
    if (s.listStyle !== undefined && s.item === undefined) fail(`${what}.listStyle needs an item`);
    if (s.item !== undefined) {
      let itemOptions: Record<string, Record<string, string>> | undefined;
      if (s.itemOptions !== undefined) {
        itemOptions = {};
        for (const [prop, map] of Object.entries(mapping(s.itemOptions, `${what}.itemOptions`))) {
          const name = text(prop, NAME, `${what}.itemOptions key`);
          itemOptions[name] = {};
          for (const [value, key] of Object.entries(mapping(map, `${what}.itemOptions.${name}`))) {
            itemOptions[name][text(value, ID, `${what}.itemOptions.${name} key`)] = text(
              key,
              KEY,
              `${what}.itemOptions.${name}.${value}`,
            );
          }
          if (Object.keys(itemOptions[name]).length === 0)
            fail(`${what}.itemOptions.${name} must not be empty`);
        }
        if (Object.keys(itemOptions).length === 0) fail(`${what}.itemOptions must not be empty`);
      }
      return {
        ...base,
        variable,
        ...(itemOptions ? { itemOptions } : {}),
        item: text(s.item, KEY, `${what}.item`),
        ...(s.listStyle !== undefined
          ? { listStyle: oneOf(s.listStyle, ['plain'] as const, 'plain', `${what}.listStyle`) }
          : {}),
      };
    }
    return { ...base, variable };
  });

  const actions = list(root.actions, 'actions').map((item, i) => {
    const a = record(item, `actions[${i}]`, [
      'id',
      'label',
      'resubmitLabel',
      'style',
      'workingLabel',
      'confirmLabel',
      'complete',
      'kind',
    ]);
    if (a.kind !== undefined) {
      if (a.kind !== 'print') fail(`actions[${i}].kind must be print`);
      for (const key of ['complete', 'workingLabel', 'confirmLabel', 'resubmitLabel']) {
        if (a[key] !== undefined) fail(`actions[${i}]: a print action takes no ${key}`);
      }
      const label = text(a.label, KEY, `actions[${i}].label`);
      return {
        raw: {},
        action: {
          id: text(a.id, ID, `actions[${i}].id`),
          label,
          style: oneOf(a.style, STYLES, 'default', `actions[${i}].style`),
          workingLabel: label,
          kind: 'print' as const,
          complete: {} as Record<string, Completion>,
        },
      };
    }
    return {
      raw: mapping(a.complete, `actions[${i}].complete`),
      action: {
        id: text(a.id, ID, `actions[${i}].id`),
        label: text(a.label, KEY, `actions[${i}].label`),
        resubmitLabel: optionalText(a.resubmitLabel, KEY, `actions[${i}].resubmitLabel`),
        style: oneOf(a.style, STYLES, 'default', `actions[${i}].style`),
        workingLabel: text(a.workingLabel, KEY, `actions[${i}].workingLabel`),
        confirmLabel: optionalText(a.confirmLabel, KEY, `actions[${i}].confirmLabel`),
        complete: {} as Record<string, Completion>,
      },
    };
  });
  if (actions.length > 0 && actions.every((a) => a.action.kind === 'print')) {
    fail('actions need one that completes the task');
  }
  if (actions.length === 0) fail('actions must not be empty');
  const actionIds = new Set(actions.map((a) => a.action.id));
  if (actionIds.size !== actions.length) fail('action ids must be unique');

  const fields = list(root.fields, 'fields').map((item, i): Field => {
    const what = `fields[${i}]`;
    const f = record(item, what, [
      'name',
      'label',
      'type',
      'format',
      'hint',
      'placeholder',
      'rows',
      'identity',
      'min',
      'max',
      'decimal',
      'step',
      'default',
      'suffix',
      'fixedLength',
      'options',
      'table',
      'revealedBy',
      'requiredMessage',
      'rangeMessage',
      'emailMessage',
      'requiredWhenListed',
      'source',
      'sourceWhen',
      'file',
      'contacts',
      'when',
      'labelWhen',
      'defaultWhen',
      'disabledWhen',
    ]);
    const type = oneOf(f.type, FIELD_TYPES, 'text', `${what}.type`);
    only(f, 'number', ['min', 'decimal', 'step'], what);
    only(f, 'select', ['sourceWhen'], what);
    only(f, 'number', ['disabledWhen'], what);
    if (f.max !== undefined && type !== 'number' && !(type === 'date' && f.max === 'today')) {
      fail(`${what}.max needs type number (or "today" on a date)`);
    }
    if (f.rangeMessage !== undefined && !['number', 'date', 'time'].includes(type)) {
      fail(`${what}.rangeMessage needs type number, date or time`);
    }
    only(f, 'text', ['suffix', 'fixedLength'], what);
    if (f.options !== undefined && type !== 'radio') fail(`${what}.options needs type radio`);
    only(f, 'rows', ['table'], what);
    if (
      f.default !== undefined &&
      !['text', 'number', 'radio', 'checkbox', 'select'].includes(type)
    ) {
      fail(`${what}.default needs type text, number, radio, checkbox or select`);
    }
    if (
      type === 'checkbox' &&
      f.default !== undefined &&
      !['true', 'false'].includes(f.default as string)
    ) {
      fail(`${what}.default of a checkbox is "true" or "false"`);
    }
    if (f.decimal !== undefined && f.decimal !== true) fail(`${what}.decimal must be true`);
    only(f, 'email', ['emailMessage', 'requiredWhenListed'], what);
    only(f, 'select', ['source'], what);
    only(f, 'file', ['file'], what);
    only(f, 'contacts', ['contacts'], what);
    only(f, 'textarea', ['rows'], what);
    if (f.identity !== undefined && (f.identity !== true || !['text', 'email'].includes(type))) {
      fail(`${what}.identity must be true on a text or email field`);
    }
    const revealedBy = optionalText(f.revealedBy, ID, `${what}.revealedBy`);
    if (revealedBy !== undefined && !actionIds.has(revealedBy))
      fail(`${what}.revealedBy names no action`);
    if (revealedBy && actions.find((x) => x.action.id === revealedBy)?.action.kind === 'print') {
      fail(`${what}.revealedBy names a print action`);
    }
    const field: Field = {
      name: text(f.name, NAME, `${what}.name`),
      label: text(f.label, KEY, `${what}.label`),
      type,
      format: oneOf(f.format, FORMATS, 'text', `${what}.format`),
      hint: optionalText(f.hint, KEY, `${what}.hint`),
      placeholder: optionalText(f.placeholder, KEY, `${what}.placeholder`),
      rows: f.rows === undefined ? undefined : integer(f.rows, `${what}.rows`, 1, 50),
      identity: f.identity === true ? true : undefined,
      min: f.min === undefined ? undefined : integer(f.min, `${what}.min`, -1e9, 1e9),
      max:
        f.max === undefined || type === 'date'
          ? undefined
          : integer(f.max, `${what}.max`, -1e9, 1e9),
      notAfterToday: type === 'date' && f.max === 'today' ? true : undefined,
      decimal: f.decimal === true ? true : undefined,
      step: f.step === undefined ? undefined : integer(f.step, `${what}.step`, 1, 1e9),
      default:
        f.default === undefined
          ? undefined
          : typeof f.default === 'string' && f.default.length <= 200
            ? f.default
            : fail(`${what}.default must be a text of at most 200 characters`),
      suffix: optionalText(f.suffix, SUFFIX, `${what}.suffix`),
      fixedLength:
        f.fixedLength === undefined
          ? undefined
          : integer(f.fixedLength, `${what}.fixedLength`, 1, 64),
      revealedBy,
      requiredMessage: optionalText(f.requiredMessage, KEY, `${what}.requiredMessage`),
      rangeMessage: optionalText(f.rangeMessage, KEY, `${what}.rangeMessage`),
      emailMessage: optionalText(f.emailMessage, KEY, `${what}.emailMessage`),
    };
    if (f.disabledWhen !== undefined) {
      field.disabledWhen = condition(f.disabledWhen, `${what}.disabledWhen`);
    }
    if (f.when !== undefined) field.when = condition(f.when, `${what}.when`);
    if (f.labelWhen !== undefined) {
      const labels = list(f.labelWhen, `${what}.labelWhen`).map((l, j) => {
        const lw = record(l, `${what}.labelWhen[${j}]`, ['when', 'label']);
        return {
          when: condition(lw.when, `${what}.labelWhen[${j}].when`),
          label: text(lw.label, KEY, `${what}.labelWhen[${j}].label`),
        };
      });
      if (labels.length === 0) fail(`${what}.labelWhen must not be empty`);
      field.labelWhen = labels;
    }
    if (f.defaultWhen !== undefined) {
      if (!['text', 'textarea', 'number', 'email', 'date', 'time'].includes(type)) {
        fail(`${what}.defaultWhen needs type text, textarea, number, email, date or time`);
      }
      const entries = list(f.defaultWhen, `${what}.defaultWhen`).map((e, j) => {
        const dw = record(e, `${what}.defaultWhen[${j}]`, ['when', 'value', 'from']);
        const when = condition(dw.when, `${what}.defaultWhen[${j}].when`);
        if ((dw.value === undefined) === (dw.from === undefined)) {
          fail(`${what}.defaultWhen[${j}] needs exactly one of value and from`);
        }
        if (dw.from !== undefined) {
          return { when, from: text(dw.from, NAME, `${what}.defaultWhen[${j}].from`) };
        }
        if (typeof dw.value !== 'string' || dw.value.length > 200) {
          fail(`${what}.defaultWhen[${j}].value must be a text of at most 200 characters`);
        }
        return { when, value: dw.value };
      });
      if (entries.length === 0) fail(`${what}.defaultWhen must not be empty`);
      field.defaultWhen = entries;
    }
    if (type === 'number' && field.rangeMessage && field.min === undefined) {
      fail(`${what}.rangeMessage needs min`);
    }
    if (type === 'radio') {
      const options = list(f.options, `${what}.options`).map((o, j) => {
        const opt = record(o, `${what}.options[${j}]`, ['value', 'label', 'hint']);
        return {
          value: text(opt.value, OPTION, `${what}.options[${j}].value`),
          label: text(opt.label, KEY, `${what}.options[${j}].label`),
          hint: optionalText(opt.hint, KEY, `${what}.options[${j}].hint`),
        };
      });
      if (options.length < 2) fail(`${what}.options needs at least two choices`);
      if (new Set(options.map((o) => o.value)).size !== options.length) {
        fail(`${what}.options values must be unique`);
      }
      // `""` (3.3): no choice made yet; with a requiredMessage the user must pick one.
      if (
        field.default !== undefined &&
        field.default !== '' &&
        !options.some((o) => o.value === field.default)
      ) {
        fail(`${what}.default must be one of the options or ""`);
      }
      field.options = options;
    }
    if (type === 'rows') {
      const r = record(f.table, `${what}.table`, [
        'legend',
        'add',
        'removeAria',
        'minRows',
        'columns',
        'requiredMessage',
        'incompleteMessage',
        'formatMessage',
        'orderColumn',
        'itemTitle',
        'display',
        'maxRows',
        'countFrom',
        'legendHidden',
        'singleRowPlain',
        'rowNotices',
        'lines',
        'swap',
      ]);
      const columns = list(r.columns, `${what}.table.columns`).map((c, j): Column => {
        const cw = `${what}.table.columns[${j}]`;
        const col = record(c, cw, [
          'name',
          'type',
          'label',
          'placeholder',
          'format',
          'maxLength',
          'fixedLength',
          'options',
          'min',
          'max',
          'decimal',
          'default',
          'optional',
          'when',
          'rangeMessage',
          'fillFrom',
          'lockFirst',
          'followFirst',
          'notBeforePrevious',
        ]);
        const ctype = oneOf(col.type, COLUMN_TYPES, 'text', `${cw}.type`);
        const onlyColumn = (types: ColumnType[], keys: string[]) => {
          for (const key of keys) {
            if (col[key] !== undefined && !types.includes(ctype)) {
              fail(`${cw}.${key} needs type ${types.join(' or ')}`);
            }
          }
        };
        onlyColumn(['text'], ['format', 'maxLength', 'fixedLength']);
        onlyColumn(['radio', 'select'], ['options']);
        onlyColumn(['number'], ['min', 'decimal']);
        // A date or time column takes its own message too (a wrong or future date, a wrong time).
        onlyColumn(['number', 'date', 'time'], ['rangeMessage']);
        if (
          col.max !== undefined &&
          ctype !== 'number' &&
          !(ctype === 'date' && col.max === 'today')
        ) {
          fail(`${cw}.max needs type number (or "today" on a date)`);
        }
        if (col.label === undefined && col.placeholder === undefined) {
          fail(`${cw} needs a label or a placeholder`);
        }
        if (col.decimal !== undefined && col.decimal !== true) fail(`${cw}.decimal must be true`);
        if (col.optional !== undefined && col.optional !== true)
          fail(`${cw}.optional must be true`);
        const extra: Partial<Column> = {};
        if (ctype === 'radio' || ctype === 'select') {
          const options = list(col.options, `${cw}.options`).map((o, k) => {
            const opt = record(o, `${cw}.options[${k}]`, ['value', 'label']);
            return {
              value: text(opt.value, OPTION, `${cw}.options[${k}].value`),
              label: text(opt.label, KEY, `${cw}.options[${k}].label`),
            };
          });
          if (options.length < 2) fail(`${cw}.options needs at least two choices`);
          if (new Set(options.map((o) => o.value)).size !== options.length) {
            fail(`${cw}.options values must be unique`);
          }
          extra.options = options;
        }
        if (ctype === 'number') {
          if (col.min !== undefined) extra.min = integer(col.min, `${cw}.min`, -1e9, 1e9);
          if (col.max !== undefined) extra.max = integer(col.max, `${cw}.max`, -1e9, 1e9);
          if (col.decimal === true) extra.decimal = true;
        }
        if (ctype === 'date' && col.max === 'today') extra.notAfterToday = true;
        if (col.default !== undefined) {
          if (typeof col.default !== 'string' || col.default.length > 100) {
            fail(`${cw}.default must be a text of at most 100 characters`);
          }
          if (extra.options && !extra.options.some((o) => o.value === col.default)) {
            fail(`${cw}.default must be one of the options`);
          }
          extra.default = col.default;
        }
        if (col.optional === true) extra.optional = true;
        if (col.when !== undefined) extra.when = condition(col.when, `${cw}.when`, 'column');
        if (col.rangeMessage !== undefined) {
          extra.rangeMessage = text(col.rangeMessage, KEY, `${cw}.rangeMessage`);
        }
        if (col.fillFrom !== undefined) {
          extra.fillFrom = list(col.fillFrom, `${cw}.fillFrom`).map((s, k) => {
            const src = record(s, `${cw}.fillFrom[${k}]`, ['field', 'when']);
            return {
              field: text(src.field, NAME, `${cw}.fillFrom[${k}].field`),
              ...(src.when !== undefined
                ? { when: condition(src.when, `${cw}.fillFrom[${k}].when`) }
                : {}),
            };
          });
          if (extra.fillFrom.length === 0) fail(`${cw}.fillFrom must not be empty`);
        }
        for (const key of ['lockFirst', 'followFirst'] as const) {
          if (col[key] === undefined) continue;
          if (col[key] !== true) fail(`${cw}.${key} must be true`);
          extra[key] = true;
        }
        if (extra.lockFirst && !extra.fillFrom) fail(`${cw}.lockFirst needs fillFrom`);
        if (col.notBeforePrevious !== undefined) {
          if (!['date', 'time'].includes(ctype))
            fail(`${cw}.notBeforePrevious needs type date or time`);
          const nb = record(col.notBeforePrevious, `${cw}.notBeforePrevious`, [
            'message',
            'sameAs',
          ]);
          extra.notBeforePrevious = {
            message: text(nb.message, KEY, `${cw}.notBeforePrevious.message`),
            ...(nb.sameAs !== undefined
              ? { sameAs: text(nb.sameAs, NAME, `${cw}.notBeforePrevious.sameAs`) }
              : {}),
          };
        }
        return {
          name: text(col.name, NAME, `${cw}.name`),
          type: ctype,
          label: optionalText(col.label, KEY, `${cw}.label`),
          ...extra,
          maxLength:
            col.maxLength === undefined
              ? undefined
              : integer(col.maxLength, `${what}.table.columns[${j}].maxLength`, 1, 500),
          fixedLength:
            col.fixedLength === undefined
              ? undefined
              : integer(col.fixedLength, `${what}.table.columns[${j}].fixedLength`, 1, 64),
          placeholder: optionalText(col.placeholder, KEY, `${cw}.placeholder`),
          format:
            col.format === undefined
              ? undefined
              : oneOf(
                  col.format,
                  COLUMN_FORMATS,
                  COLUMN_FORMATS[0],
                  `${what}.table.columns[${j}].format`,
                ),
        };
      });
      if (columns.length === 0) fail(`${what}.table.columns must not be empty`);
      if (new Set(columns.map((c) => c.name)).size !== columns.length) {
        fail(`${what}.table.columns names must be unique`);
      }
      const names = new Set(columns.map((c) => c.name));
      for (const c of columns) {
        for (const read of c.when ? columnsOf(c.when) : []) {
          if (!names.has(read) || read === c.name) {
            fail(`${what}.table.columns.${c.name}.when reads no other column`);
          }
        }
      }
      const orderColumn = optionalText(r.orderColumn, NAME, `${what}.table.orderColumn`);
      if (orderColumn && names.has(orderColumn)) {
        fail(`${what}.table.orderColumn must not be a column`);
      }
      field.table = {
        legend: text(r.legend, KEY, `${what}.table.legend`),
        add: text(r.add, KEY, `${what}.table.add`),
        removeAria: text(r.removeAria, KEY, `${what}.table.removeAria`),
        minRows: integer(r.minRows, `${what}.table.minRows`, 0, 20),
        columns,
        requiredMessage: text(r.requiredMessage, KEY, `${what}.table.requiredMessage`),
        incompleteMessage: text(r.incompleteMessage, KEY, `${what}.table.incompleteMessage`),
        formatMessage: text(r.formatMessage, KEY, `${what}.table.formatMessage`),
        ...(orderColumn ? { orderColumn } : {}),
        display: oneOf(r.display, ['list', 'tabs'] as const, 'list', `${what}.table.display`),
      };
      const tbl = field.table;
      tbl.itemTitle = optionalText(r.itemTitle, KEY, `${what}.table.itemTitle`);
      if (r.maxRows !== undefined) {
        tbl.maxRows = integer(r.maxRows, `${what}.table.maxRows`, Math.max(1, tbl.minRows), 50);
      }
      tbl.countFrom = optionalText(r.countFrom, NAME, `${what}.table.countFrom`);
      if (tbl.display === 'tabs' && !tbl.itemTitle)
        fail(`${what}.table display tabs needs itemTitle`);
      if (tbl.display === 'tabs' && tbl.columns.some((c) => !c.label)) {
        fail(`${what}.table display tabs needs a label on every column`);
      }
      if (tbl.countFrom && tbl.maxRows === undefined) fail(`${what}.table.countFrom needs maxRows`);
      for (const c of columns) {
        const same = c.notBeforePrevious?.sameAs;
        if (same !== undefined && (!names.has(same) || same === c.name)) {
          fail(`${what}.table.columns.${c.name}.notBeforePrevious.sameAs names no other column`);
        }
      }
      for (const key of ['legendHidden', 'singleRowPlain'] as const) {
        if (r[key] === undefined) continue;
        if (r[key] !== true) fail(`${what}.table.${key} must be true`);
        tbl[key] = true;
      }
      if (r.rowNotices !== undefined) {
        if (tbl.display !== 'tabs') fail(`${what}.table.rowNotices needs display tabs`);
        tbl.rowNotices = list(r.rowNotices, `${what}.table.rowNotices`).map((n, k) => {
          const nw = `${what}.table.rowNotices[${k}]`;
          const rn = record(n, nw, ['text', 'tone', 'when']);
          const when = condition(rn.when, `${nw}.when`, 'column');
          for (const read of columnsOf(when)) {
            if (!names.has(read)) fail(`${nw}.when reads no column`);
          }
          return {
            text: text(rn.text, KEY, `${nw}.text`),
            tone: oneOf(rn.tone, TONES, 'info', `${nw}.tone`),
            when,
          };
        });
      }
      if (r.lines !== undefined) {
        if (tbl.display !== 'tabs') fail(`${what}.table.lines needs display tabs`);
        const lines = list(r.lines, `${what}.table.lines`).map((line, k) => {
          const cols = list(line, `${what}.table.lines[${k}]`).map((n, m) =>
            text(n, NAME, `${what}.table.lines[${k}][${m}]`),
          );
          if (cols.length === 0 || cols.length > 4) {
            fail(`${what}.table.lines[${k}] holds one to four columns`);
          }
          return cols;
        });
        if (lines.flat().join(',') !== columns.map((c) => c.name).join(',')) {
          fail(`${what}.table.lines must hold every column once, in column order`);
        }
        tbl.lines = lines;
      }
      if (r.swap !== undefined) {
        const sw = record(r.swap, `${what}.table.swap`, ['columns', 'label']);
        const pair = list(sw.columns, `${what}.table.swap.columns`).map((n, k) =>
          text(n, NAME, `${what}.table.swap.columns[${k}]`),
        );
        const adjacent = tbl.lines?.some((line) =>
          line.some((n, k) => n === pair[0] && line[k + 1] === pair[1]),
        );
        if (pair.length !== 2 || !adjacent) {
          fail(`${what}.table.swap.columns must be two adjacent columns of one line`);
        }
        tbl.swap = {
          columns: [pair[0], pair[1]],
          label: text(sw.label, KEY, `${what}.table.swap.label`),
        };
      }
    }
    if (f.requiredWhenListed !== undefined) {
      const r = record(f.requiredWhenListed, `${what}.requiredWhenListed`, ['field', 'message']);
      field.requiredWhenListed = {
        field: text(r.field, NAME, `${what}.requiredWhenListed.field`),
        message: text(r.message, KEY, `${what}.requiredWhenListed.message`),
      };
    }
    if (type === 'select') {
      const s = record(f.source, `${what}.source`, [
        'registry',
        'value',
        'label',
        'formats',
        'error',
        'parent',
        'pickSingle',
      ]);
      const formats: Record<string, Format> = {};
      if (s.formats !== undefined) {
        for (const [prop, format] of Object.entries(mapping(s.formats, `${what}.source.formats`))) {
          formats[text(prop, NAME, `${what}.source.formats key`)] = oneOf(
            format,
            FORMATS,
            'text',
            `${what}.source.formats.${prop}`,
          );
        }
      }
      field.source = {
        registry: text(s.registry, ID, `${what}.source.registry`),
        value: text(s.value, NAME, `${what}.source.value`),
        label: text(s.label, KEY, `${what}.source.label`),
        formats,
        error: text(s.error, KEY, `${what}.source.error`),
      };
      if (s.pickSingle !== undefined) {
        if (s.pickSingle !== true) fail(`${what}.source.pickSingle must be true`);
        field.source.pickSingle = true;
      }
      if (s.parent !== undefined) {
        const p = record(s.parent, `${what}.source.parent`, ['field', 'property', 'match']);
        field.source.parent = {
          field: text(p.field, NAME, `${what}.source.parent.field`),
          property: text(p.property, NAME, `${what}.source.parent.property`),
          match: optionalText(p.match, NAME, `${what}.source.parent.match`) ?? '',
          registry: '',
          parentValue: '',
        };
      }
      if (f.sourceWhen !== undefined) {
        const base = field.source;
        field.sourceWhen = nonEmptyList(f.sourceWhen, `${what}.sourceWhen`).map((e, k) => {
          const w = record(e, `${what}.sourceWhen[${k}]`, ['when', 'registry']);
          return {
            when: condition(w.when, `${what}.sourceWhen[${k}].when`),
            source: {
              ...base,
              registry: text(w.registry, ID, `${what}.sourceWhen[${k}].registry`),
            },
          };
        });
      }
    }
    if (type === 'file') {
      const u = record(f.file, `${what}.file`, [
        'category',
        'accept',
        'maxBytes',
        'dropLabel',
        'existingVariable',
        'existingFilename',
      ]);
      field.file = {
        category: text(u.category, ID, `${what}.file.category`),
        accept: text(u.accept, ACCEPT, `${what}.file.accept`),
        maxBytes: integer(u.maxBytes, `${what}.file.maxBytes`, 1, MAX_UPLOAD),
        dropLabel: text(u.dropLabel, KEY, `${what}.file.dropLabel`),
        existingVariable: text(u.existingVariable, NAME, `${what}.file.existingVariable`),
        existingFilename: text(u.existingFilename, KEY, `${what}.file.existingFilename`),
      };
    }
    if (type === 'contacts') {
      const c = record(f.contacts, `${what}.contacts`, [
        'legend',
        'namePlaceholder',
        'emailPlaceholder',
        'add',
        'removeAria',
        'nameMessage',
        'emailMessage',
        'duplicateMessage',
        'notField',
      ]);
      field.contacts = {
        legend: text(c.legend, KEY, `${what}.contacts.legend`),
        namePlaceholder: text(c.namePlaceholder, KEY, `${what}.contacts.namePlaceholder`),
        emailPlaceholder: text(c.emailPlaceholder, KEY, `${what}.contacts.emailPlaceholder`),
        add: text(c.add, KEY, `${what}.contacts.add`),
        removeAria: text(c.removeAria, KEY, `${what}.contacts.removeAria`),
        nameMessage: text(c.nameMessage, KEY, `${what}.contacts.nameMessage`),
        emailMessage: text(c.emailMessage, KEY, `${what}.contacts.emailMessage`),
        duplicateMessage: text(c.duplicateMessage, KEY, `${what}.contacts.duplicateMessage`),
      };
      if (c.notField !== undefined) {
        const n = record(c.notField, `${what}.contacts.notField`, ['field', 'message']);
        field.contacts.notField = {
          field: text(n.field, NAME, `${what}.contacts.notField.field`),
          message: text(n.message, KEY, `${what}.contacts.notField.message`),
        };
      }
    }
    return field;
  });

  const byName = new Map(fields.map((f) => [f.name, f]));
  if (byName.size !== fields.length) fail('field names must be unique');
  for (const f of fields) {
    if (f.requiredWhenListed && byName.get(f.requiredWhenListed.field)?.type !== 'contacts') {
      fail(`${f.name}.requiredWhenListed must name a contacts field`);
    }
    if (f.contacts?.notField && byName.get(f.contacts.notField.field)?.type !== 'email') {
      fail(`${f.name}.contacts.notField must name an email field`);
    }
  }
  // A cascading select's parent is an earlier select, so the chain has no cycle.
  fields.forEach((f, i) => {
    const parent = f.source?.parent;
    if (!parent) return;
    const target = byName.get(parent.field);
    if (!target?.source || fields.indexOf(target) >= i) {
      fail(`${f.name}.source.parent.field must name an earlier select`);
    }
    parent.registry = target.source.registry;
    parent.parentValue = target.source.value;
    if (!parent.match) parent.match = target.source.value;
  });
  for (const f of fields) {
    const from = f.table?.countFrom;
    if (from && byName.get(from)?.type !== 'number') {
      fail(`${f.name}.table.countFrom must name a number field`);
    }
  }
  const named = (when: When | undefined, what: string) => {
    for (const name of when ? fieldsOf(when) : []) {
      const target = byName.get(name);
      if (!target || NO_INPUT.includes(target.type))
        fail(`${what} reads '${name}', which is no input field`);
    }
  };
  for (const f of fields) {
    for (const c of f.table?.columns ?? []) {
      c.fillFrom?.forEach((src, k) => {
        const target = byName.get(src.field);
        if (
          !target ||
          !['text', 'number', 'date', 'time', 'radio', 'select'].includes(target.type)
        ) {
          fail(`${f.name}.table.columns.${c.name}.fillFrom[${k}] names no input field`);
        }
        named(src.when, `${f.name}.table.columns.${c.name}.fillFrom[${k}].when`);
      });
    }
  }
  for (const f of fields) {
    named(f.when, `${f.name}.when`);
    if (f.when && fieldsOf(f.when).includes(f.name)) fail(`${f.name}.when reads the field itself`);
    f.labelWhen?.forEach((l, j) => named(l.when, `${f.name}.labelWhen[${j}].when`));
    named(f.disabledWhen, `${f.name}.disabledWhen`);
    f.sourceWhen?.forEach((w, j) => named(w.when, `${f.name}.sourceWhen[${j}].when`));
    f.defaultWhen?.forEach((d, j) => {
      named(d.when, `${f.name}.defaultWhen[${j}].when`);
      if (fieldsOf(d.when).includes(f.name)) fail(`${f.name}.defaultWhen reads the field itself`);
      if (d.from !== undefined) {
        const source = byName.get(d.from);
        if (!source || NO_INPUT.includes(source.type) || d.from === f.name)
          fail(`${f.name}.defaultWhen[${j}].from reads '${d.from}', which is no other input field`);
      }
    });
  }
  summary.forEach((s, i) => named(s.when, `summary[${i}].when`));

  const rules = list(root.rules, 'rules').map((item, i): Rule => {
    const what = `rules[${i}]`;
    const r = record(item, what, [
      'when',
      'field',
      'in',
      'notIn',
      'required',
      'maxItems',
      'message',
    ]);
    const fieldName = text(r.field, NAME, `${what}.field`);
    const target = byName.get(fieldName);
    if (!target || NO_INPUT.includes(target.type)) fail(`${what}.field names no input field`);
    const when = condition(r.when, `${what}.when`);
    named(when, `${what}.when`);
    const tests = ['in', 'notIn', 'required', 'maxItems'].filter((k) => r[k] !== undefined);
    if (tests.length !== 1) fail(`${what} has exactly one of in, notIn, required, maxItems`);
    const rule: Rule = { when, field: fieldName, message: text(r.message, KEY, `${what}.message`) };
    const choices = (raw: unknown, key: string) =>
      list(raw, `${what}.${key}`).map((v, j) => text(v, OPTION_OR_EMPTY, `${what}.${key}[${j}]`));
    if (r.in !== undefined) rule.in = choices(r.in, 'in');
    if (r.notIn !== undefined) rule.notIn = choices(r.notIn, 'notIn');
    if ((rule.in ?? rule.notIn)?.length === 0) fail(`${what} needs at least one value`);
    if (r.required !== undefined) {
      if (r.required !== true) fail(`${what}.required must be true`);
      rule.required = true;
    }
    if (r.maxItems !== undefined) {
      if (!['rows', 'contacts'].includes(target.type)) fail(`${what}.maxItems needs a list field`);
      rule.maxItems = integer(r.maxItems, `${what}.maxItems`, 0, 100);
    }
    return rule;
  });

  for (const { raw: complete, action } of actions) {
    for (const [variable, entry] of Object.entries(complete)) {
      text(variable, NAME, `actions.${action.id}.complete key`);
      const c = record(entry, `actions.${action.id}.complete.${variable}`, [
        'value',
        'field',
        'type',
      ]);
      const type = oneOf(c.type, VARIABLE_TYPES, 'String', `${action.id}.${variable}.type`);
      if (c.field !== undefined) {
        const name = text(c.field, NAME, `${action.id}.${variable}.field`);
        const field = byName.get(name);
        if (!field || NO_INPUT.includes(field.type)) {
          fail(`${action.id}.${variable} takes a field that is no input`);
        }
        const json = ['contacts', 'file', 'rows'].includes(field.type);
        if (json !== (type === 'Json')) {
          fail(
            `${action.id}.${variable}: contacts, file and rows fields complete as Json, others not`,
          );
        }
        if (field.type === 'checkbox' && type !== 'Boolean') {
          fail(`${action.id}.${variable}: a checkbox completes as Boolean`);
        }
        action.complete[variable] = { field: name, type };
      } else if (['string', 'number', 'boolean'].includes(typeof c.value) && type !== 'Json') {
        action.complete[variable] = { value: c.value as string | number | boolean, type };
      } else {
        fail(`${action.id}.${variable} needs a value or a field`);
      }
    }
  }

  if (root.actionsWhenComplete === true) {
    const completing = actions.find((x) => x.action.kind !== 'print');
    const revealed = Object.values(completing?.action.complete ?? {}).some(
      (c) => 'field' in c && fields.find((f) => f.name === c.field)?.revealedBy,
    );
    if (revealed) {
      fail('actionsWhenComplete: the completing action completes a field revealed by an action');
    }
  }

  const notices = list(root.notices, 'notices').map((item, i): Notice => {
    const what = `notices[${i}]`;
    const n = record(item, what, [
      'label',
      'variable',
      'text',
      'show',
      'when',
      'tone',
      'placement',
    ]);
    if ((n.variable === undefined) === (n.text === undefined)) {
      fail(`${what} has exactly one of variable, text`);
    }
    const notice: Notice = { show: oneOf(n.show, SHOWS, 'always', `${what}.show`) };
    if (n.variable !== undefined) {
      notice.label = text(n.label, KEY, `${what}.label`);
      notice.variable = text(n.variable, NAME, `${what}.variable`);
    } else {
      notice.label = optionalText(n.label, KEY, `${what}.label`);
      notice.text = text(n.text, KEY, `${what}.text`);
    }
    const when = optionalCondition(n.when, `${what}.when`);
    named(when, `${what}.when`);
    if (when) notice.when = when;
    if (n.tone !== undefined) notice.tone = oneOf(n.tone, TONES, 'info', `${what}.tone`);
    if (n.placement !== undefined) {
      notice.placement = oneOf(
        n.placement,
        ['afterActions'] as const,
        'afterActions',
        `${what}.placement`,
      );
    }
    return notice;
  });

  let layout: Layout | undefined;
  if (root.layout !== undefined) {
    const l = record(root.layout, 'layout', ['type', 'sections']);
    const type = oneOf(l.type, ['tabs', 'sections'] as const, 'tabs', 'layout.type');
    const placed = new Map<string, string>();
    const sections = list(l.sections, 'layout.sections').map((item, i): Section => {
      const what = `layout.sections[${i}]`;
      const sec = record(item, what, ['id', 'title', 'titleWhen', 'fields', 'when', 'lines']);
      const id = text(sec.id, ID, `${what}.id`);
      const names = list(sec.fields, `${what}.fields`).map((n, j) => {
        const name = text(n, NAME, `${what}.fields[${j}]`);
        const field = byName.get(name);
        if (!field) fail(`${what}.fields[${j}] names no field`);
        if (field.revealedBy) fail(`${what}.fields[${j}] is revealed by an action, not placed`);
        if (placed.has(name)) fail(`${what}.fields[${j}] '${name}' is already in a section`);
        placed.set(name, id);
        return name;
      });
      if (names.length === 0) fail(`${what}.fields must not be empty`);
      const when = optionalCondition(sec.when, `${what}.when`);
      named(when, `${what}.when`);
      if (when && fieldsOf(when).some((n) => names.includes(n))) {
        fail(`${what}.when reads a field of its own section`);
      }
      let lines: string[][] | undefined;
      if (sec.lines !== undefined) {
        lines = list(sec.lines, `${what}.lines`).map((line, k) => {
          const cols = list(line, `${what}.lines[${k}]`).map((n, m) =>
            text(n, NAME, `${what}.lines[${k}][${m}]`),
          );
          if (cols.length === 0 || cols.length > 3)
            fail(`${what}.lines[${k}] holds one to three fields`);
          return cols;
        });
        if (lines.flat().join(',') !== names.join(',')) {
          fail(`${what}.lines must hold every field of the section once, in order`);
        }
      }
      return {
        id,
        title: text(sec.title, KEY, `${what}.title`),
        ...(sec.titleWhen !== undefined
          ? {
              titleWhen: list(sec.titleWhen, `${what}.titleWhen`).map((e, j) => {
                const r = record(e, `${what}.titleWhen[${j}]`, ['when', 'title']);
                return {
                  when: condition(r.when, `${what}.titleWhen[${j}].when`),
                  title: text(r.title, KEY, `${what}.titleWhen[${j}].title`),
                };
              }),
            }
          : {}),
        fields: names,
        ...(when ? { when } : {}),
        ...(lines ? { lines } : {}),
      };
    });
    if (sections.length === 0) fail('layout.sections must not be empty');
    if (new Set(sections.map((x) => x.id)).size !== sections.length) {
      fail('layout section ids must be unique');
    }
    const unplaced = fields.find((f) => !f.revealedBy && !placed.has(f.name));
    if (unplaced) fail(`field '${unplaced.name}' is in no layout section`);
    for (const sec of sections) {
      if (!sec.when) continue;
      for (const name of sec.fields) byName.get(name)!.sectionWhen = sec.when;
    }
    layout = { type, sections };
  }

  return {
    version: 1,
    form,
    process: text(root.process, NAME, 'process'),
    i18n: text(root.i18n, ID, 'i18n'),
    intro: {
      edit: text(intro.edit, KEY, 'intro.edit'),
      readOnly: text(intro.readOnly, KEY, 'intro.readOnly'),
      resubmission: optionalText(intro.resubmission, KEY, 'intro.resubmission'),
    },
    resubmittedWhen,
    banner,
    summary,
    fields,
    notices,
    actions: actions.map((a) => a.action),
    rules,
    ...(layout ? { layout } : {}),
    ...markRequired(root.markRequired),
    ...(root.hints !== undefined
      ? { hints: oneOf(root.hints, ['below'] as const, 'below', 'hints') }
      : {}),
    ...(root.noticeStyle !== undefined
      ? { noticeStyle: oneOf(root.noticeStyle, ['text'] as const, 'text', 'noticeStyle') }
      : {}),
    ...actionsWhenComplete(root.actionsWhenComplete),
    ...(root.completeness !== undefined
      ? {
          completeness: (() => {
            const c = record(root.completeness, 'completeness', ['incomplete', 'complete']);
            return {
              incomplete: text(c.incomplete, KEY, 'completeness.incomplete'),
              complete: text(c.complete, KEY, 'completeness.complete'),
            };
          })(),
        }
      : {}),
    ...(root.printDocument !== undefined
      ? { printDocument: printDocument(root.printDocument, fields) }
      : {}),
  };
}

function actionsWhenComplete(raw: unknown): { actionsWhenComplete?: true } {
  if (raw === undefined) return {};
  if (raw !== true) fail('actionsWhenComplete must be true');
  return { actionsWhenComplete: true };
}

function printOptions(raw: unknown, what: string): { value: string; label: string }[] {
  const options = list(raw, what).map((o, i) => {
    const r = record(o, `${what}[${i}]`, ['value', 'label']);
    return {
      value: text(r.value, /^[A-Za-z0-9_-]{1,63}$/, `${what}[${i}].value`),
      label: text(r.label, KEY, `${what}[${i}].label`),
    };
  });
  if (options.length === 0) fail(`${what} must not be empty`);
  return options;
}

/** Checks a definition's print document: its texts are keys, a table names a rows field and its columns. */
function printDocument(raw: unknown, fields: Field[]): PrintDocument {
  const byName = new Map(fields.map((f) => [f.name, f]));
  const root = record(raw, 'printDocument', ['header', 'sections', 'footer']);
  const h = record(root.header, 'printDocument.header', [
    'lines',
    'title',
    'subtitle',
    'legal',
    'note',
    'logoLeft',
    'logoCenter',
    'mark',
  ]);
  const IMAGE = /^[a-z0-9][a-z0-9-]{0,60}\.(png|jpg|svg)$/;
  const header = {
    lines: list(h.lines ?? [], 'printDocument.header.lines').map((k, i) =>
      text(k, KEY, `printDocument.header.lines[${i}]`),
    ),
    title: text(h.title, KEY, 'printDocument.header.title'),
    ...(h.subtitle !== undefined
      ? { subtitle: text(h.subtitle, KEY, 'printDocument.header.subtitle') }
      : {}),
    ...(h.legal !== undefined ? { legal: text(h.legal, KEY, 'printDocument.header.legal') } : {}),
    ...(h.note !== undefined ? { note: text(h.note, KEY, 'printDocument.header.note') } : {}),
    ...(h.logoLeft !== undefined
      ? { logoLeft: text(h.logoLeft, IMAGE, 'printDocument.header.logoLeft') }
      : {}),
    ...(h.logoCenter !== undefined
      ? { logoCenter: text(h.logoCenter, IMAGE, 'printDocument.header.logoCenter') }
      : {}),
    ...(h.mark !== undefined ? { mark: text(h.mark, KEY, 'printDocument.header.mark') } : {}),
  };
  const cell = (rawCell: unknown, what: string): PrintCell => {
    const c = mapping(rawCell, what);
    const span = c.span === undefined ? 1 : integer(c.span, `${what}.span`, 1, 4);
    const caption = (k: string) =>
      c[k] !== undefined ? { [k]: text(c[k], KEY, `${what}.${k}`) } : {};
    if (c.value !== undefined) {
      record(c, what, ['value', 'caption', 'span']);
      return {
        kind: 'value',
        span,
        name: text(c.value, NAME, `${what}.value`),
        ...caption('caption'),
      };
    }
    if (c.choice !== undefined) {
      record(c, what, ['choice', 'caption', 'lead', 'options', 'span']);
      const name = text(c.choice, NAME, `${what}.choice`);
      const field = byName.get(name);
      let options: { value: string; label: string }[];
      if (c.options !== undefined) options = printOptions(c.options, `${what}.options`);
      else if (field?.type === 'radio' && field.options)
        options = field.options.map((o) => ({ value: o.value, label: o.label }));
      else fail(`${what}: '${name}' is no radio field, so the choice needs options`);
      return { kind: 'choice', span, name, options, ...caption('caption'), ...caption('lead') };
    }
    if (c.text !== undefined) {
      record(c, what, ['text', 'span']);
      return { kind: 'text', span, text: text(c.text, KEY, `${what}.text`) };
    }
    for (const kind of ['signature', 'stamp', 'today'] as const) {
      if (c[kind] !== undefined) {
        record(c, what, kind === 'stamp' ? [kind, 'span', 'rows'] : [kind, 'span']);
        const rowSpan = c.rows === undefined ? undefined : integer(c.rows, `${what}.rows`, 1, 2);
        return {
          kind,
          span,
          ...(rowSpan && rowSpan > 1 ? { rowSpan } : {}),
          caption: text(c[kind], KEY, `${what}.${kind}`),
        };
      }
    }
    if (c.table !== undefined) {
      record(c, what, ['table', 'columns', 'numbered']);
      const name = text(c.table, NAME, `${what}.table`);
      const field = byName.get(name);
      if (field?.type !== 'rows') fail(`${what}.table names no rows field`);
      const known = new Map(field.table!.columns.map((col) => [col.name, col]));
      const columns = nonEmptyList(c.columns, `${what}.columns`).map((rawCol, j) => {
        const col = record(rawCol, `${what}.columns[${j}]`, ['column', 'caption', 'options']);
        const column = text(col.column, NAME, `${what}.columns[${j}].column`);
        if (!known.has(column))
          fail(`${what}.columns[${j}]: '${column}' is no column of '${name}'`);
        return {
          column,
          caption: text(col.caption, KEY, `${what}.columns[${j}].caption`),
          ...(col.options !== undefined
            ? { options: printOptions(col.options, `${what}.columns[${j}].options`) }
            : known.get(column)!.options
              ? {
                  options: known
                    .get(column)!
                    .options!.map((o) => ({ value: o.value, label: o.label })),
                }
              : {}),
        };
      });
      if (c.numbered !== undefined && typeof c.numbered !== 'boolean')
        fail(`${what}.numbered must be a boolean`);
      return { kind: 'table', span: 4, name, numbered: c.numbered === true, columns };
    }
    return fail(`${what} needs one of value, choice, text, signature, stamp, today, table`);
  };
  const sections = list(root.sections, 'printDocument.sections').map((rawSec, i) => {
    const what = `printDocument.sections[${i}]`;
    const sec = record(rawSec, what, ['title', 'hint', 'rows']);
    return {
      title: text(sec.title, KEY, `${what}.title`),
      ...(sec.hint !== undefined ? { hint: text(sec.hint, KEY, `${what}.hint`) } : {}),
      rows: nonEmptyList(sec.rows, `${what}.rows`).map((rawRow, j) => {
        const row = record(rawRow, `${what}.rows[${j}]`, ['label', 'cells']);
        return {
          ...(row.label !== undefined
            ? { label: text(row.label, KEY, `${what}.rows[${j}].label`) }
            : {}),
          cells: nonEmptyList(row.cells, `${what}.rows[${j}].cells`).map((rc, k) =>
            cell(rc, `${what}.rows[${j}].cells[${k}]`),
          ),
        };
      }),
    };
  });
  if (sections.length === 0) fail('printDocument.sections must not be empty');
  const footer = list(root.footer ?? [], 'printDocument.footer').map((k, i) =>
    text(k, KEY, `printDocument.footer[${i}]`),
  );
  return { header, sections, footer };
}

function markRequired(raw: unknown): { markRequired?: true } {
  if (raw === undefined) return {};
  if (raw !== true) fail('markRequired must be true');
  return { markRequired: true };
}

/** Where conditions read: the form's current inputs and the task's variables. */
export interface FormState {
  inputs: Record<string, unknown>;
  data: Record<string, unknown>;
  now?: Date;
}

/** Whether a field is shown (and so checked and sent) in this state. */
export function fieldShown(field: Field, state: FormState): boolean {
  return evaluate(field.when, state) && evaluate(field.sectionWhen, state);
}

/** A section's title now: the first `titleWhen` that holds, else its title. */
export function sectionTitle(section: Section, state: FormState): string {
  return section.titleWhen?.find((e) => holds(e.when, state))?.title ?? section.title;
}

/** Whether a layout section is shown in this state. */
export function sectionShown(section: Section, state: FormState): boolean {
  return evaluate(section.when, state);
}

/** The `select` source in force in this state: the first matching `sourceWhen`, else `source`. */
export function activeSource(field: Field, state: FormState): FieldSource | undefined {
  return field.sourceWhen?.find((w) => evaluate(w.when, state))?.source ?? field.source;
}

/** A field's label key in this state: the first matching `labelWhen`, else `label`. */
export function fieldLabel(field: Field, state: FormState): string {
  return field.labelWhen?.find((l) => evaluate(l.when, state))?.label ?? field.label;
}

/** Whether a summary row's or notice's condition holds (none = always). */
export function holds(when: When | undefined, state: FormState): boolean {
  return evaluate(when, state);
}

/** Whether an element with this `show` rule is drawn. */
export function shown(show: Show, readOnly: boolean): boolean {
  return show === 'always' || (show === 'readOnly' ? readOnly : !readOnly);
}

/** True for a value worth drawing: not null, undefined or an empty string. */
export function present(value: unknown): boolean {
  return value !== null && value !== undefined && value !== '';
}

/** True when a summary row has something to show: any of its template variables, or its variable. */
export function summaryPresent(item: SummaryItem, data: Record<string, unknown>): boolean {
  return item.template
    ? item.template.variables.some((v) => present(data[v]))
    : present(data[item.variable]);
}

/**
 * The entries of a list variable: a JSON array as it comes from history or a
 * Json variable, or a JSON string of one. Anything else is an empty list.
 */
export function listEntries(value: unknown): Record<string, unknown>[] {
  let parsed = value;
  if (typeof value === 'string' && value.trim()) {
    try {
      parsed = JSON.parse(value);
    } catch {
      return [];
    }
  }
  return Array.isArray(parsed)
    ? parsed.filter((e): e is Record<string, unknown> => typeof e === 'object' && e !== null)
    : [];
}

/** The interpolation values for a text key: each named variable, `—` when absent. */
export function interpolation(
  names: string[],
  source: Record<string, unknown>,
): Record<string, string> {
  return Object.fromEntries(names.map((n) => [n, present(source[n]) ? String(source[n]) : '—']));
}

/** The fields an action reveals before it can be confirmed. */
export function revealedFields(definition: FormDefinition, actionId: string): Field[] {
  return definition.fields.filter((f) => f.revealedBy === actionId);
}

/** True while the task is open and the definition's resubmission marker is set. */
export function isResubmission(
  definition: FormDefinition,
  data: Record<string, unknown>,
  readOnly: boolean,
): boolean {
  return !readOnly && !!definition.resubmittedWhen && present(data[definition.resubmittedWhen]);
}
