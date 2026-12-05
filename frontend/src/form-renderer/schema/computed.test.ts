import { describe, expect, it } from 'vitest';
import { InvalidDefinition, parseDefinition } from './definition';
import { applyChange, initialInputs } from './values';

/** A computed default: the count follows the kind while the user has not typed over it. */
function raw(): Record<string, unknown> {
  return {
    version: 1,
    form: 'computed',
    process: 'demo',
    i18n: 'demo',
    intro: { edit: 'i.edit', readOnly: 'i.ro' },
    summary: [],
    notices: [],
    fields: [
      {
        name: 'kind',
        label: 'f.kind',
        type: 'radio',
        default: 'single',
        options: [
          { value: 'single', label: 'o.single' },
          { value: 'multiple', label: 'o.multiple' },
        ],
      },
      {
        name: 'count',
        label: 'f.count',
        type: 'number',
        min: 1,
        max: 5,
        defaultWhen: [
          { when: { field: 'kind', in: ['single'] }, value: '1' },
          { when: { field: 'kind', in: ['multiple'] }, value: '' },
        ],
      },
      {
        name: 'rows',
        label: 'f.rows',
        type: 'rows',
        table: {
          legend: 't.legend',
          add: 't.add',
          removeAria: 't.remove',
          minRows: 1,
          maxRows: 5,
          countFrom: 'count',
          columns: [{ name: 'name', label: 'c.name' }],
          requiredMessage: 't.required',
          incompleteMessage: 't.incomplete',
          formatMessage: 't.format',
        },
      },
    ],
    actions: [
      {
        id: 'submit',
        label: 'a.submit',
        style: 'primary',
        workingLabel: 'a.working',
        complete: { count: { field: 'count', type: 'Integer' } },
      },
    ],
  };
}

const parse = (r = raw()) => parseDefinition(r, 'computed');

describe('a computed default', () => {
  it('starts at the matching value unless the variable is set', () => {
    const d = parse();
    expect(initialInputs(d, {}, (k) => k).count).toBe('1');
    expect(initialInputs(d, { kind: 'multiple' }, (k) => k).count).toBe('');
    expect(initialInputs(d, { count: 3, kind: 'multiple' }, (k) => k).count).toBe('3');
  });

  it('follows its condition while the user has not typed over it, and stays editable', () => {
    const d = parse();
    const start = initialInputs(d, {}, (k) => k);
    const multiple = applyChange(d, start, 'kind', 'multiple');
    expect(multiple.count).toBe('');
    const back = applyChange(d, multiple, 'kind', 'single');
    expect(back.count).toBe('1');
    expect((back.rows as unknown[]).length).toBe(1);
    const typed = applyChange(d, applyChange(d, back, 'kind', 'multiple'), 'count', '3');
    expect((typed.rows as unknown[]).length).toBe(3);
    // The user's own value stays when the condition changes.
    expect(applyChange(d, typed, 'kind', 'single').count).toBe('3');
  });

  it('resizes a countFrom table that follows the computed field', () => {
    const d = parse();
    const start = { ...initialInputs(d, {}, (k) => k), count: '' };
    const two = applyChange(d, { ...start, kind: 'multiple', count: '2' }, 'kind', 'single');
    expect(two.count).toBe('2');
    const fresh = applyChange(d, applyChange(d, start, 'kind', 'multiple'), 'kind', 'single');
    expect(fresh.count).toBe('1');
    expect((fresh.rows as unknown[]).length).toBe(1);
  });

  it.each([
    ['on a radio', (f: Record<string, unknown>[]) => (f[0].defaultWhen = [])],
    ['an empty list', (f: Record<string, unknown>[]) => (f[1].defaultWhen = [])],
    [
      'a condition on the field itself',
      (f: Record<string, unknown>[]) =>
        (f[1].defaultWhen = [{ when: { field: 'count', empty: true }, value: '1' }]),
    ],
    [
      'a value that is no text',
      (f: Record<string, unknown>[]) =>
        (f[1].defaultWhen = [{ when: { field: 'kind', in: ['single'] }, value: 1 }]),
    ],
    [
      'an unknown key',
      (f: Record<string, unknown>[]) =>
        (f[1].defaultWhen = [{ when: { field: 'kind', in: ['single'] }, value: '1', js: 'x' }]),
    ],
  ])('refuses %s', (_, mutate) => {
    const r = raw();
    mutate(r.fields as Record<string, unknown>[]);
    expect(() => parse(r)).toThrow(InvalidDefinition);
  });
});
