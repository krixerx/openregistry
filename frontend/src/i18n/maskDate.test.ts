import { describe, expect, it } from 'vitest';
import { maskDate } from './dateFormat';

describe('maskDate', () => {
  it('adds the separators while the digits are typed', () => {
    expect(maskDate('22112026', 'dd/mm/yyyy')).toBe('22/11/2026');
    expect(maskDate('2', 'dd/mm/yyyy', '')).toBe('2');
    expect(maskDate('22', 'dd/mm/yyyy', '2')).toBe('22/');
    expect(maskDate('22/1', 'dd/mm/yyyy', '22/')).toBe('22/1');
    expect(maskDate('20261122', 'yyyy-mm-dd')).toBe('2026-11-22');
  });

  it('keeps a pasted date with other separators and drops extra digits', () => {
    expect(maskDate('22.11.2026', 'dd/mm/yyyy')).toBe('22/11/2026');
    expect(maskDate('221120269', 'dd/mm/yyyy')).toBe('22/11/2026');
  });

  it('deletes the digit before a separator on backspace', () => {
    expect(maskDate('22', 'dd/mm/yyyy', '22/')).toBe('2');
  });
});
