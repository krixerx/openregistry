import { describe, expect, it } from 'vitest';

import { checkLanguageArgument } from './language';

describe('checkLanguageArgument', () => {
  it('accepts a two-letter lowercase code', () => {
    expect(checkLanguageArgument('es')).toEqual({ ok: true, language: 'es' });
  });

  it('accepts a missing language and sets none', () => {
    expect(checkLanguageArgument(undefined)).toEqual({ ok: true });
  });

  it.each([
    ['ES'],
    ['es-MX'],
    ['spa'],
    ['e'],
    [''],
    ['es\r\nX-Injected: 1'],
    ['*'],
    [7],
    [null],
    [['es']],
  ])('refuses %j with the typed envelope', (value) => {
    expect(checkLanguageArgument(value)).toEqual({
      ok: false,
      error: {
        ok: false,
        status: 400,
        code: 'INVALID_ARGUMENT',
        message:
          'Tool argument "language" must be a two-letter lowercase language code, such as "es".',
        retryable: false,
      },
    });
  });
});
