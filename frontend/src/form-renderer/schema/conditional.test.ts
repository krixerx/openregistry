import { describe, expect, it } from 'vitest';
import { fieldLabel, fieldShown, holds, InvalidDefinition, parseDefinition } from './definition';
import { completion, type Inputs } from './values';

/** A small definition using every conditional element of 3.3. */
function raw(): Record<string, unknown> {
  return {
    version: 1,
    form: 'cond',
    process: 'p',
    i18n: 'cond',
    intro: { edit: 'intro.edit', readOnly: 'intro.readOnly' },
    summary: [
      { label: 's.late', variable: 'lateText', when: { variable: 'isLate', in: ['true'] } },
    ],
    fields: [
      {
        name: 'declarant',
        label: 'f.declarant',
        type: 'radio',
        default: 'parents',
        options: [
          { value: 'parents', label: 'o.parents' },
          { value: 'owner', label: 'o.owner' },
          { value: 'director', label: 'o.director' },
        ],
      },
      {
        name: 'directorName',
        label: 'f.directorName',
        type: 'text',
        requiredMessage: 'e.directorName',
        when: { field: 'declarant', in: ['director'] },
      },
      {
        name: 'coOwnerDeclared',
        label: 'f.coOwnerDeclared',
        type: 'radio',
        default: 'yes',
        options: [
          { value: 'yes', label: 'o.yes' },
          { value: 'no', label: 'o.no' },
        ],
      },
      {
        name: 'coOwnerCode',
        label: 'f.coOwnerCode',
        labelWhen: [{ when: { field: 'declarant', in: ['owner'] }, label: 'f.coOwnerCodeSelf' }],
        type: 'text',
        requiredMessage: 'e.coOwnerCode',
        when: { field: 'coOwnerDeclared', notIn: ['no'] },
      },
    ],
    notices: [
      { text: 'n.late', tone: 'warning', when: { variable: 'isLate', in: ['true'] } },
      { label: 'n.reason', variable: 'reason' },
    ],
    rules: [
      {
        when: { field: 'declarant', in: ['director'] },
        field: 'coOwnerDeclared',
        in: ['no'],
        message: 'e.directorSoleOwner',
      },
    ],
    actions: [
      {
        id: 'submit',
        label: 'a.submit',
        workingLabel: 'a.working',
        complete: {
          declarant: { field: 'declarant', type: 'String' },
          directorName: { field: 'directorName', type: 'String' },
          coOwnerDeclared: { field: 'coOwnerDeclared', type: 'String' },
          coOwnerCode: { field: 'coOwnerCode', type: 'String' },
        },
      },
    ],
  };
}

const d = () => parseDefinition(raw(), 'cond');
const inputs = (change: Inputs = {}): Inputs => ({
  declarant: 'parents',
  directorName: '',
  coOwnerDeclared: 'yes',
  coOwnerCode: '84022500208',
  ...change,
});
const submit = (i: Inputs, data: Record<string, unknown> = {}) =>
  completion(d(), d().actions[0], i, data);

describe('conditional fields', () => {
  it('hides a field while its condition fails and sends it empty, unchecked', () => {
    const def = d();
    const director = def.fields.find((f) => f.name === 'directorName')!;
    expect(fieldShown(director, { inputs: inputs(), data: {} })).toBe(false);
    expect(submit(inputs({ coOwnerDeclared: 'no', coOwnerCode: '123' }))).toMatchObject({
      variables: {
        directorName: { value: '', type: 'String' },
        coOwnerCode: { value: '', type: 'String' },
      },
    });
  });

  it('checks a shown field and the form rules on it, in form order', () => {
    const result = submit(inputs({ declarant: 'director' }));
    expect('errors' in result && result.errors.map((e) => e.key)).toEqual([
      'e.directorName',
      'e.directorSoleOwner',
    ]);
    expect(
      submit(inputs({ declarant: 'director', directorName: 'Dra. Ana', coOwnerDeclared: 'no' })),
    ).toMatchObject({ variables: { directorName: { value: 'Dra. Ana' } } });
  });

  it('switches a label while its condition holds', () => {
    const coOwnerCode = d().fields.find((f) => f.name === 'coOwnerCode')!;
    expect(fieldLabel(coOwnerCode, { inputs: inputs(), data: {} })).toBe('f.coOwnerCode');
    expect(fieldLabel(coOwnerCode, { inputs: inputs({ declarant: 'owner' }), data: {} })).toBe(
      'f.coOwnerCodeSelf',
    );
  });

  it('gates summary rows and notices on variables', () => {
    const def = d();
    expect(holds(def.summary[0].when, { inputs: {}, data: { isLate: true } })).toBe(true);
    expect(holds(def.notices[0].when, { inputs: {}, data: { isLate: false } })).toBe(false);
    expect(def.notices[0]).toMatchObject({ text: 'n.late', tone: 'warning' });
    expect(def.notices[1]).toMatchObject({ label: 'n.reason', variable: 'reason' });
  });
});

describe('conditional elements outside the shape are refused whole', () => {
  it.each([
    [
      'a rule on an unknown field',
      (r: Record<string, unknown>) => {
        (r.rules as Record<string, unknown>[])[0].field = 'nope';
      },
    ],
    [
      'a rule with two tests',
      (r: Record<string, unknown>) => {
        (r.rules as Record<string, unknown>[])[0].required = true;
      },
    ],
    [
      'a rule with an unknown key',
      (r: Record<string, unknown>) => {
        (r.rules as Record<string, unknown>[])[0].level = 'x';
      },
    ],
    [
      'maxItems on a text field',
      (r: Record<string, unknown>) => {
        (r.rules as Record<string, unknown>[])[0] = {
          when: { field: 'declarant', in: ['owner'] },
          field: 'coOwnerCode',
          maxItems: 1,
          message: 'e.x',
        };
      },
    ],
    [
      'a when reading an unknown field',
      (r: Record<string, unknown>) => {
        (r.fields as Record<string, unknown>[])[1].when = { field: 'nope', in: ['x'] };
      },
    ],
    [
      'a when reading the field itself',
      (r: Record<string, unknown>) => {
        (r.fields as Record<string, unknown>[])[1].when = { field: 'directorName', empty: true };
      },
    ],
    [
      'a notice with variable and text',
      (r: Record<string, unknown>) => {
        (r.notices as Record<string, unknown>[])[0].variable = 'x';
      },
    ],
    [
      'a notice with another tone',
      (r: Record<string, unknown>) => {
        (r.notices as Record<string, unknown>[])[0].tone = 'error';
      },
    ],
    [
      'an empty labelWhen',
      (r: Record<string, unknown>) => {
        (r.fields as Record<string, unknown>[])[3].labelWhen = [];
      },
    ],
  ])('refuses %s', (_, mutate) => {
    const r = raw();
    mutate(r);
    expect(() => parseDefinition(r, 'cond')).toThrow(InvalidDefinition);
  });
});
