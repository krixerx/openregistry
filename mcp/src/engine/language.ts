const LANGUAGE_CODE = /^[a-z]{2}$/;

export interface InvalidLanguage {
  ok: false;
  status: 400;
  code: 'INVALID_ARGUMENT';
  message: string;
  retryable: false;
}

export type LanguageCheck = { ok: true; language?: string } | { ok: false; error: InvalidLanguage };

/**
 * Checks only the shape of the agent's `language`; the engine matches it against the pack's
 * languages and falls back to the pack default.
 */
export function checkLanguageArgument(value: unknown): LanguageCheck {
  if (value === undefined) return { ok: true };
  if (typeof value === 'string' && LANGUAGE_CODE.test(value)) return { ok: true, language: value };
  return {
    ok: false,
    error: {
      ok: false,
      status: 400,
      code: 'INVALID_ARGUMENT',
      message:
        'Tool argument "language" must be a two-letter lowercase language code, such as "es".',
      retryable: false,
    },
  };
}
