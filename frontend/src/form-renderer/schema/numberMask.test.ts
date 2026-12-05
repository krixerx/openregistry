import { describe, expect, it } from 'vitest';
import { maskNumber } from './numberMask';

describe('maskNumber', () => {
  it('keeps no more whole digits than the maximum has', () => {
    expect(maskNumber('38555', 42)).toBe('38');
    expect(maskNumber('955', 6)).toBe('9');
    expect(maskNumber('9321154', 9000)).toBe('9321');
    expect(maskNumber('145655', 70)).toBe('14');
  });

  it('drops letters and, for a whole number, the decimal separator', () => {
    expect(maskNumber('0,5', 6)).toBe('0');
    expect(maskNumber('3e2', 9000)).toBe('32');
  });

  it('keeps one decimal separator where fractions are allowed', () => {
    expect(maskNumber('48,55', 70, true)).toBe('48.55');
    expect(maskNumber('4.8.5', 70, true)).toBe('4.85');
  });
});
