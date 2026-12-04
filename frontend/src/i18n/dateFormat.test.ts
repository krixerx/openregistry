// @vitest-environment happy-dom
import { afterEach, describe, expect, it } from 'vitest';
import { displayToIso, isoToDisplay, packDate, setDateFormat } from './dateFormat';
import { formatDate, formatDateTime } from './format';
import { parseCatalog } from '../pack/catalog';

const catalog = (extra: Record<string, unknown>) => ({
  version: 1,
  namespaces: ['catalog', 'names'],
  services: {},
  issuers: {},
  ...extra,
});

describe('the pack date format', () => {
  afterEach(() => setDateFormat(null));

  it('converts between ISO and dd/mm/yyyy both ways', () => {
    expect(isoToDisplay('2026-01-07', 'dd/mm/yyyy')).toBe('07/01/2026');
    expect(isoToDisplay('2026-01-07', 'mm/dd/yyyy')).toBe('01/07/2026');
    expect(displayToIso('07/01/2026', 'dd/mm/yyyy')).toBe('2026-01-07');
    expect(displayToIso('7/1/2026', 'dd/mm/yyyy')).toBe('2026-01-07');
    expect(displayToIso('07/01/26', 'dd/mm/yyyy')).toBeNull();
    expect(displayToIso('2026-01-07', 'yyyy-mm-dd')).toBe('2026-01-07');
  });

  it('formats shown ISO values only when the pack sets a format', () => {
    expect(packDate('2026-01-07')).toBe('2026-01-07');
    setDateFormat('dd/mm/yyyy');
    expect(packDate('2026-01-07')).toBe('07/01/2026');
    expect(packDate('2026-01-10T08:30:00Z')).toBe('10/01/2026 08:30');
    expect(packDate('Ana')).toBe('Ana');
    expect(formatDate('2026-03-04T12:00:00', { month: 'short', day: 'numeric' })).toBe(
      '04/03/2026',
    );
    expect(formatDate('2026-03-04T12:00:00', { weekday: 'long' })).not.toContain('/');
    expect(formatDateTime('2026-03-04T12:00:00')).toMatch(/^04\/03\/2026 12/);
  });

  it('is an optional catalog key with a fixed set of values', () => {
    expect(parseCatalog(catalog({})).dateFormat).toBeUndefined();
    expect(parseCatalog(catalog({ dateFormat: 'dd/mm/yyyy' })).dateFormat).toBe('dd/mm/yyyy');
    expect(() => parseCatalog(catalog({ dateFormat: 'd.m.y' }))).toThrow();
  });
});
