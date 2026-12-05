import { describe, expect, it } from 'vitest';
import { InvalidDefinition, parseDefinition, activeSource } from './definition';
import { applyChange, initialInputs } from './values';

function definition(sourceWhen: unknown) {
  const source = { registry: 'physicians', value: 'name', label: 'o', error: 'e' };
  return {
    version: 1,
    form: 'f',
    process: 'p',
    i18n: 'f',
    intro: { edit: 'a', readOnly: 'b' },
    fields: [
      {
        name: 'role',
        label: 'f.role',
        type: 'radio',
        default: 'physician',
        options: [
          { value: 'physician', label: 'o.p' },
          { value: 'midwife', label: 'o.m' },
        ],
      },
      { name: 'who', label: 'f.who', type: 'select', source, sourceWhen },
    ],
    actions: [
      {
        id: 'submit',
        label: 'a',
        style: 'primary',
        workingLabel: 'w',
        complete: { who: { field: 'who', type: 'String' } },
      },
    ],
  };
}

const MIDWIFE = [{ when: { field: 'role', in: ['midwife'] }, registry: 'midwives' }];

describe('select sourceWhen', () => {
  it('reads the registry of the first condition that holds', () => {
    const def = parseDefinition(definition(MIDWIFE), 'f');
    const who = def.fields[1];
    expect(activeSource(who, { inputs: { role: 'physician' }, data: {} })?.registry).toBe(
      'physicians',
    );
    expect(activeSource(who, { inputs: { role: 'midwife' }, data: {} })?.registry).toBe('midwives');
  });

  it('clears the chosen name when the registry changes, keeps it otherwise', () => {
    const def = parseDefinition(definition(MIDWIFE), 'f');
    let inputs = initialInputs(def, { who: 'Dra. Ana' }, (k) => k);
    expect(inputs.who).toBe('Dra. Ana');
    inputs = applyChange(def, inputs, 'role', 'midwife');
    expect(inputs.who).toBe('');
    inputs = applyChange(def, { ...inputs, who: 'Marisol' }, 'role', 'midwife');
    expect(inputs.who).toBe('Marisol');
  });

  it('refuses an empty list and a non-select field', () => {
    expect(() => parseDefinition(definition([]), 'f')).toThrow(InvalidDefinition);
    const bad = definition(MIDWIFE);
    (bad.fields[0] as Record<string, unknown>).sourceWhen = MIDWIFE;
    expect(() => parseDefinition(bad, 'f')).toThrow(InvalidDefinition);
  });
});
