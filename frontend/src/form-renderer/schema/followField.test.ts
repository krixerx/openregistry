import { describe, expect, it } from 'vitest';
import { InvalidDefinition, parseDefinition } from './definition';
import { applyChange, initialInputs } from './values';

function definition(defaultWhen: unknown) {
  return {
    version: 1,
    form: 'f',
    process: 'p',
    i18n: 'f',
    intro: { edit: 'a', readOnly: 'b' },
    fields: [
      { name: 'boss', label: 'f.boss', type: 'text' },
      { name: 'who', label: 'f.who', type: 'text', defaultWhen },
    ],
    actions: [
      {
        id: 'submit',
        label: 'a',
        style: 'primary',
        workingLabel: 'w',
        complete: { boss: { field: 'boss', type: 'String' } },
      },
    ],
  };
}

const FROM = [{ when: { field: 'boss', empty: false }, from: 'boss' }];

describe('defaultWhen from another field', () => {
  it('follows the field while untouched and lets the user type over it', () => {
    const def = parseDefinition(definition(FROM), 'f');
    let inputs = initialInputs(def, {}, (k) => k);
    inputs = applyChange(def, inputs, 'boss', 'Dra. Ana Pérez');
    expect(inputs.who).toBe('Dra. Ana Pérez');
    inputs = applyChange(def, inputs, 'boss', 'Dr. Luis Gómez');
    expect(inputs.who).toBe('Dr. Luis Gómez');
    inputs = applyChange(def, inputs, 'who', 'Someone else');
    inputs = applyChange(def, inputs, 'boss', 'Dra. Rosa Díaz');
    expect(inputs.who).toBe('Someone else');
  });

  it('refuses both value and from, a missing field and itself', () => {
    const both = [{ when: { field: 'boss', empty: false }, from: 'boss', value: 'x' }];
    expect(() => parseDefinition(definition(both), 'f')).toThrow(InvalidDefinition);
    const missing = [{ when: { field: 'boss', empty: false }, from: 'nobody' }];
    expect(() => parseDefinition(definition(missing), 'f')).toThrow(InvalidDefinition);
    const itself = [{ when: { field: 'boss', empty: false }, from: 'who' }];
    expect(() => parseDefinition(definition(itself), 'f')).toThrow(InvalidDefinition);
  });
});

describe('number disabledWhen', () => {
  it('is accepted on a number field only', () => {
    const base = definition(FROM) as { fields: Record<string, unknown>[] };
    base.fields.push({
      name: 'n',
      label: 'f.n',
      type: 'number',
      disabledWhen: { field: 'boss', in: ['x'] },
    });
    expect(parseDefinition(base, 'f').fields[2].disabledWhen).toBeDefined();
    base.fields[0].disabledWhen = { field: 'who', in: ['x'] };
    expect(() => parseDefinition(base, 'f')).toThrow(InvalidDefinition);
  });
});
