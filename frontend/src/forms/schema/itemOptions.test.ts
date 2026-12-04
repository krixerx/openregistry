import { describe, expect, it } from 'vitest';
import { InvalidDefinition, parseDefinition } from './definition';

function raw(summary: unknown) {
  return {
    version: 1,
    form: 'review',
    process: 'p',
    i18n: 'review',
    intro: { edit: 'i.e', readOnly: 'i.r' },
    summary: [summary],
    fields: [],
    actions: [
      {
        id: 'ok',
        label: 'a.ok',
        workingLabel: 'a.w',
        complete: { decision: { value: 'approve', type: 'String' } },
      },
    ],
  };
}

describe('summary itemOptions', () => {
  it('keeps the coded values of a list item', () => {
    const def = parseDefinition(
      raw({
        label: 's.entries',
        variable: 'entries',
        item: 's.item',
        itemOptions: { sex: { female: 's.codes.female', male: 's.codes.male' } },
      }),
      'review',
    );
    expect(def.summary[0].itemOptions).toEqual({
      sex: { female: 's.codes.female', male: 's.codes.male' },
    });
  });

  it('refuses itemOptions without an item', () => {
    expect(() =>
      parseDefinition(
        raw({ label: 's.x', variable: 'x', itemOptions: { sex: { female: 'k' } } }),
        'review',
      ),
    ).toThrow(InvalidDefinition);
  });

  it.each([
    ['with a template', { template: 's.t', variables: ['x'] }],
    ['with options', { variable: 'x', options: { a: 's.a' } }],
  ])('refuses itemOptions %s', (_, kind) => {
    expect(() =>
      parseDefinition(
        raw({ label: 's.x', ...kind, itemOptions: { sex: { female: 'k' } } }),
        'review',
      ),
    ).toThrow(InvalidDefinition);
  });

  it.each([
    ['a text', 'x'],
    ['a list per property', { sex: [] }],
    ['a text per property', { sex: 'female' }],
    ['an empty map', {}],
    ['an empty property map', { sex: {} }],
    ['a bad property name', { 'se x': { female: 'k' } }],
    ['a bad code', { sex: { 'fe male': 'k' } }],
  ])('refuses itemOptions that is %s', (_, itemOptions) => {
    expect(() =>
      parseDefinition(raw({ label: 's.x', variable: 'x', item: 's.item', itemOptions }), 'review'),
    ).toThrow(InvalidDefinition);
  });
});
