import { readdirSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import { describe, expect, it } from 'vitest';
import { PROCESSES } from '../../pack/paths';
import { readCamundaForm } from './camundaForm';
import { InvalidDefinition } from './definition';

function serviceForms(): { id: string; json: unknown }[] {
  return readdirSync(PROCESSES).flatMap((service) =>
    readdirSync(join(PROCESSES, service))
      .filter((f) => f.endsWith('.form'))
      .map((f) => ({
        id: f.slice(0, -'.form'.length),
        json: JSON.parse(readFileSync(join(PROCESSES, service, f), 'utf8')),
      })),
  );
}

function minimal(extra: Record<string, unknown> = {}) {
  return {
    id: 'sample',
    type: 'default',
    schemaVersion: 19,
    components: [
      {
        id: 'Field_note',
        type: 'textfield',
        key: 'note',
        label: 'fields.note',
        validate: { required: true },
        openregistry: { requiredMessage: 'errors.note' },
      },
    ],
    openregistry: {
      version: 1,
      process: 'sampleProcess',
      intro: { edit: 'intro.edit', readOnly: 'intro.readOnly' },
      actions: [
        {
          id: 'submit',
          label: 'actions.submit',
          style: 'primary',
          workingLabel: 'actions.working',
          complete: { note: { field: 'note', type: 'String' } },
        },
      ],
      texts: { en: { fields: { note: 'Note' } } },
    },
    ...extra,
  };
}

describe('readCamundaForm', () => {
  it('reads every service form into the model with its texts', () => {
    const forms = serviceForms();
    expect(forms.length).toBeGreaterThan(0);
    for (const { id, json } of forms) {
      const { definition, texts } = readCamundaForm(json, id);
      expect(definition.form).toBe(id);
      expect(definition.i18n).toBe(id);
      expect(Object.keys(texts)).toContain('en');
    }
  });

  it('maps form-js properties onto the model', () => {
    const { definition, texts } = readCamundaForm(minimal(), 'sample');
    expect(definition.fields[0]).toMatchObject({
      name: 'note',
      type: 'text',
      label: 'fields.note',
      requiredMessage: 'errors.note',
    });
    expect(texts.en).toEqual({ fields: { note: 'Note' } });
  });

  it('reads an email, a bounded number and a radio with a default', () => {
    const form = minimal();
    form.components.push(
      {
        id: 'Field_mail',
        type: 'textfield',
        key: 'mail',
        label: 'fields.mail',
        validate: { validationType: 'email' },
      } as never,
      {
        id: 'Field_age',
        type: 'number',
        key: 'age',
        label: 'fields.age',
        validate: { min: 1, max: 9 },
      } as never,
      {
        id: 'Field_kind',
        type: 'radio',
        key: 'kind',
        label: 'fields.kind',
        defaultValue: 'a',
        values: [
          { value: 'a', label: 'fields.kindA' },
          { value: 'b', label: 'fields.kindB' },
        ],
      } as never,
    );
    const fields = readCamundaForm(form, 'sample').definition.fields;
    expect(fields[1]).toMatchObject({ name: 'mail', type: 'email' });
    expect(fields[2]).toMatchObject({ name: 'age', type: 'number', min: 1, max: 9 });
    expect(fields[3]).toMatchObject({ name: 'kind', type: 'radio', default: 'a' });
  });

  it('turns groups into layout sections', () => {
    const form = minimal();
    const note = form.components[0];
    form.components = [
      {
        id: 'Group_main',
        type: 'group',
        label: 'sections.main',
        components: [note],
        openregistry: { section: 'main' },
      } as never,
    ];
    (form.openregistry as Record<string, unknown>).layout = 'tabs';
    const { definition } = readCamundaForm(form, 'sample');
    expect(definition.layout).toMatchObject({
      type: 'tabs',
      sections: [{ id: 'main', title: 'sections.main', fields: ['note'] }],
    });
  });

  it('refuses a component type it does not map', () => {
    const form = minimal();
    form.components[0] = { ...form.components[0], type: 'openregistry:file' };
    expect(() => readCamundaForm(form, 'sample')).toThrow(/unsupported type 'openregistry:file'/);
  });

  it('refuses a form-js condition, which the renderer would not apply', () => {
    const form = minimal();
    form.components[0] = { ...form.components[0], conditional: { hide: '=true' } } as never;
    expect(() => readCamundaForm(form, 'sample')).toThrow(/unknown key 'conditional'/);
  });

  it('refuses a required flag without its message', () => {
    const form = minimal();
    form.components[0] = { ...form.components[0], openregistry: {} } as never;
    expect(() => readCamundaForm(form, 'sample')).toThrow(InvalidDefinition);
  });

  it('refuses a form for another id', () => {
    expect(() => readCamundaForm(minimal(), 'other')).toThrow(/not 'other'/);
  });

  it('refuses an unknown top-level key and an unknown model key', () => {
    expect(() => readCamundaForm(minimal({ extra: 1 }), 'sample')).toThrow(/unknown key 'extra'/);
    const form = minimal();
    (form.openregistry as Record<string, unknown>).colour = 'red';
    expect(() => readCamundaForm(form, 'sample')).toThrow(/unknown key 'colour'/);
  });

  it('refuses texts under a malformed language', () => {
    const form = minimal();
    (form.openregistry as Record<string, unknown>).texts = { english: {} };
    expect(() => readCamundaForm(form, 'sample')).toThrow(/invalid language/);
  });
});
