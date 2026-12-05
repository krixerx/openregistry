import { describe, expect, it } from 'vitest';
import { evaluate, InvalidCondition, localMoment, parseWhen } from './conditions';

const ctx = (inputs: Record<string, unknown>, data: Record<string, unknown> = {}) => ({
  inputs,
  data,
});

describe('the when predicate', () => {
  it('tests a field with in, notIn and empty', () => {
    expect(evaluate({ field: 'a', in: ['x', 'y'] }, ctx({ a: 'y' }))).toBe(true);
    expect(evaluate({ field: 'a', in: ['x'] }, ctx({ a: 'y' }))).toBe(false);
    expect(evaluate({ field: 'a', notIn: ['no'] }, ctx({ a: 'yes' }))).toBe(true);
    expect(evaluate({ field: 'a', notIn: ['no'] }, ctx({ a: 'no' }))).toBe(false);
    expect(evaluate({ field: 'a', empty: true }, ctx({ a: ' ' }))).toBe(true);
    expect(evaluate({ field: 'a', empty: false }, ctx({ a: [] }))).toBe(false);
    expect(evaluate({ field: 'a', empty: false }, ctx({ a: [{ x: 1 }] }))).toBe(true);
  });

  it('reads a variable, booleans as true / false', () => {
    expect(evaluate({ variable: 'isLate', in: ['true'] }, ctx({}, { isLate: true }))).toBe(true);
    expect(evaluate({ variable: 'isLate', in: ['true'] }, ctx({}, { isLate: false }))).toBe(false);
    expect(evaluate({ variable: 'missing', empty: true }, ctx({}))).toBe(true);
  });

  it('combines one level with allOf and anyOf', () => {
    const both = {
      allOf: [
        { field: 'a', in: ['1'] },
        { field: 'b', in: ['2'] },
      ],
    };
    expect(evaluate(both, ctx({ a: '1', b: '2' }))).toBe(true);
    expect(evaluate(both, ctx({ a: '1', b: '3' }))).toBe(false);
    const either = {
      anyOf: [
        { field: 'a', in: ['1'] },
        { field: 'b', in: ['2'] },
      ],
    };
    expect(evaluate(either, ctx({ a: '0', b: '2' }))).toBe(true);
    expect(evaluate(undefined, ctx({}))).toBe(true);
  });

  it('reads a column of the row inside a rows column', () => {
    const when = parseWhen({ column: 'status', in: ['active'] }, 'w', 'column');
    expect(evaluate(when, { inputs: {}, data: {}, row: { status: 'active' } })).toBe(true);
    expect(evaluate(when, { inputs: {}, data: {}, row: { status: 'inactive' } })).toBe(false);
  });

  it('tells a local date and time older than N hours, on the device clock', () => {
    const now = new Date(2026, 11, 10, 9, 0);
    const late = { field: 'd', withTime: 't', olderThanHours: 72 };
    expect(evaluate(late, { ...ctx({ d: '2026-12-07', t: '08:59' }), now })).toBe(true);
    expect(evaluate(late, { ...ctx({ d: '2026-12-07', t: '09:01' }), now })).toBe(false);
    expect(evaluate(late, { ...ctx({ d: '', t: '' }), now })).toBe(false);
    expect(evaluate(late, { ...ctx({ d: '2026-12-01', t: '' }), now })).toBe(true);
  });

  it('builds local moments without a time-zone shift and refuses impossible dates', () => {
    expect(localMoment('2026-02-30')).toBeNull();
    expect(localMoment('2026-12-07', '24:00')).toBeNull();
    expect(localMoment('2026-12-07', '08:30')!.getDate()).toBe(7);
  });

  it.each([
    ['no source', { in: ['a'] }],
    ['two sources', { field: 'a', variable: 'b', in: ['a'] }],
    ['two tests', { field: 'a', in: ['a'], empty: true }],
    ['an unknown key', { field: 'a', in: ['a'], script: 'x' }],
    ['an empty list', { field: 'a', in: [] }],
    ['a column outside rows', { column: 'a', in: ['x'] }],
    ['a nested combinator', { allOf: [{ anyOf: [{ field: 'a', in: ['x'] }] }] }],
    ['a combinator with company', { allOf: [{ field: 'a', in: ['x'] }], field: 'b' }],
    ['withTime without hours', { field: 'a', withTime: 'b', in: ['x'] }],
    ['hours on a variable', { variable: 'a', olderThanHours: 2 }],
    ['a value with markup', { field: 'a', in: ['<b>'] }],
  ])('refuses %s', (_, raw) => {
    expect(() => parseWhen(raw, 'when')).toThrow(InvalidCondition);
  });
});
