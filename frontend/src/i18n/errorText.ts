import type { TFunction } from 'i18next';
import { keysOf } from '../api/apiError';

/**
 * The reason in the current language, never the server's English message. `overrides` are service
 * texts to try first.
 */
export function errorReason(t: TFunction, e: unknown, overrides: string[] = []): string {
  return t([...overrides, ...keysOf(e)]);
}

/** The sentence `errors:action.<action>` with the reason in `{{reason}}`. */
export function actionError(
  t: TFunction,
  action: string,
  e: unknown,
  overrides: string[] = [],
): string {
  return t(`errors:action.${action}`, { reason: errorReason(t, e, overrides) });
}

/** Kept as data and turned into text when drawn, so it follows a language switch. */
export type Failure = { action: string; cause: unknown; overrides?: string[] } | { key: string };

export function failureText(t: TFunction, failure: Failure | null): string | null {
  if (!failure) return null;
  if ('key' in failure) return t(failure.key);
  return actionError(t, failure.action, failure.cause, failure.overrides);
}
