/**
 * Reads a Camunda form (`<form-id>.form`, a form-js schema deployed with the
 * process) into the form model v1 that {@link parseDefinition} checks and
 * {@link SchemaForm} draws. The layout is in docs/service-files.md, "Form
 * files": form-js properties where form-js has them, every other key of the
 * model in `openregistry` objects, the texts under `openregistry.texts`.
 */
import { InvalidDefinition, parseDefinition, type FormDefinition } from './definition';

/** A form's texts: language to the i18next namespace of the form. */
export type FormTexts = Record<string, Record<string, unknown>>;

export interface CamundaForm {
  definition: FormDefinition;
  texts: FormTexts;
}

type Json = Record<string, unknown>;

const TOP_KEYS = [
  'id',
  'type',
  'schemaVersion',
  'exporter',
  'executionPlatform',
  'executionPlatformVersion',
  'components',
  'openregistry',
];

/** Component keys form-js uses for viewing only; the model holds the same facts elsewhere. */
const VIEW_ONLY = ['id', 'showOutline', 'defaultRepetitions', 'isRepeating', 'allowAddRemove'];

const COMPONENT_KEYS = [
  ...VIEW_ONLY,
  'type',
  'key',
  'path',
  'label',
  'dateLabel',
  'timeLabel',
  'text',
  'subtype',
  'description',
  'defaultValue',
  'validate',
  'values',
  'valuesKey',
  'accept',
  'components',
  'openregistry',
];

const SIMPLE: Record<string, string> = {
  textarea: 'textarea',
  number: 'number',
  select: 'select',
  radio: 'radio',
  checkbox: 'checkbox',
};

const LANGUAGE = /^[a-z]{2}$/;

function fail(message: string): never {
  throw new InvalidDefinition(message);
}

function object(value: unknown, what: string): Json {
  if (typeof value !== 'object' || value === null || Array.isArray(value)) {
    fail(`${what} must be an object`);
  }
  return value as Json;
}

function components(value: unknown, what: string): Json[] {
  if (!Array.isArray(value)) fail(`${what} must be a list`);
  return value.map((c, i) => object(c, `${what}[${i}]`));
}

function checkKeys(component: Json, what: string) {
  const unknown = Object.keys(component).find((k) => !COMPONENT_KEYS.includes(k));
  if (unknown) fail(`${what} has an unknown key '${unknown}'`);
}

function extension(component: Json, what: string): Json {
  return component.openregistry === undefined
    ? {}
    : { ...object(component.openregistry, `${what}.openregistry`) };
}

function validation(component: Json, what: string): Json {
  return component.validate === undefined ? {} : object(component.validate, `${what}.validate`);
}

/** A `rows` column from one component of its `dynamiclist`. */
function column(component: Json, what: string): Json {
  checkKeys(component, what);
  const ext = extension(component, what);
  const { type, labelFromPlaceholder, ...rest } = ext;
  const label = component.type === 'datetime' ? component[`${String(type)}Label`] : component.label;
  const col: Json = { name: component.key, ...rest };
  if (type !== undefined) col.type = type;
  if (labelFromPlaceholder !== true) col.label = label;
  return col;
}

/** One field of the model from a component that is not a group. */
function field(component: Json, what: string): Json {
  checkKeys(component, what);
  const ext = extension(component, what);
  const validate = validation(component, what);
  const out: Json = {};
  switch (component.type) {
    case 'textfield':
      out.type = validate.validationType === 'email' ? 'email' : 'text';
      out.name = component.key;
      out.label = component.label;
      break;
    case 'datetime':
      out.type = component.subtype;
      if (out.type !== 'date' && out.type !== 'time') fail(`${what}.subtype must be date or time`);
      out.name = component.key;
      out.label = component[`${String(out.type)}Label`];
      break;
    case 'filepicker':
      out.type = 'file';
      out.name = component.key;
      out.label = component.label;
      ext.file = { ...object(ext.file, `${what}.openregistry.file`), accept: component.accept };
      break;
    case 'dynamiclist':
      out.name = component.path;
      out.label = component.label;
      if (ext.contacts !== undefined) {
        out.type = 'contacts';
      } else if (ext.table !== undefined) {
        out.type = 'rows';
        ext.table = {
          ...object(ext.table, `${what}.openregistry.table`),
          columns: components(component.components, `${what}.components`).map((c, i) =>
            column(c, `${what}.components[${i}]`),
          ),
        };
      } else {
        fail(`${what} is a dynamiclist without openregistry.contacts or openregistry.table`);
      }
      break;
    case 'text':
      out.type = 'display';
      out.name = ext.name;
      out.label = component.text;
      delete ext.name;
      break;
    default: {
      const type = SIMPLE[String(component.type)];
      if (!type) fail(`${what} has the unsupported type '${String(component.type)}'`);
      out.type = type;
      out.name = component.key;
      out.label = component.label;
    }
  }
  if (component.description !== undefined) out.hint = component.description;
  if ((validate.required === true) !== (ext.requiredMessage !== undefined)) {
    fail(`${what}: validate.required and openregistry.requiredMessage disagree`);
  }
  if (out.type === 'number') {
    if (validate.min !== undefined) out.min = validate.min;
    if (validate.max !== undefined) out.max = validate.max;
  }
  if (component.values !== undefined) out.options = component.values;
  if (component.defaultValue !== undefined) out.default = String(component.defaultValue);
  return { ...out, ...ext };
}

function texts(value: unknown): FormTexts {
  const raw = object(value ?? {}, 'openregistry.texts');
  const out: FormTexts = {};
  for (const [lang, namespace] of Object.entries(raw)) {
    if (!LANGUAGE.test(lang)) fail(`openregistry.texts has an invalid language '${lang}'`);
    out[lang] = object(namespace, `openregistry.texts.${lang}`);
  }
  return out;
}

/**
 * The model a Camunda form holds, not yet checked against format v1, and its
 * texts. {@link readCamundaForm} is the checked form of this.
 */
export function modelOf(raw: unknown): { model: Json; texts: FormTexts } {
  const root = object(raw, 'form');
  const unknown = Object.keys(root).find((k) => !TOP_KEYS.includes(k));
  if (unknown) fail(`form has an unknown key '${unknown}'`);
  if (root.type !== 'default') fail('form type must be default');
  if (typeof root.id !== 'string') fail('form id is missing');
  const { texts: rawTexts, layout, ...model } = object(root.openregistry, 'openregistry');
  const fields: Json[] = [];
  const sections: Json[] = [];
  components(root.components, 'components').forEach((component, i) => {
    const what = `components[${i}]`;
    if (component.type !== 'group') {
      fields.push(field(component, what));
      return;
    }
    checkKeys(component, what);
    const { section, ...rest } = extension(component, what);
    const children = components(component.components, `${what}.components`).map((c, j) =>
      field(c, `${what}.components[${j}]`),
    );
    fields.push(...children);
    sections.push({
      id: section,
      title: component.label,
      fields: children.map((f) => f.name),
      ...rest,
    });
  });
  if (layout === undefined && sections.length > 0) fail('groups need openregistry.layout');
  const v1: Json = { ...model, form: root.id, i18n: root.id, fields };
  if (layout !== undefined) v1.layout = { type: layout, sections };
  return { model: v1, texts: texts(rawTexts) };
}

/** Checks a fetched Camunda form against the layout above and the model, refusing it whole. */
export function readCamundaForm(raw: unknown, expectedForm: string): CamundaForm {
  const { model, texts } = modelOf(raw);
  return { definition: parseDefinition(model, expectedForm), texts };
}
