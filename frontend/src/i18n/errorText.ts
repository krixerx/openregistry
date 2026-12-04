import type { TFunction } from 'i18next';
import { keysOf } from '../api/apiError';

/**
 * The reason text for a caught error, in the active language. `overrides` are
 * pack keys tried first; the server's message is never used, because it is
 * English (design D7). A page puts the result inside its own sentence about
 * the failed action.
 */
export function errorReason(t: TFunction, e: unknown, overrides: string[] = []): string {
  return t([...overrides, ...keysOf(e)]);
}

/** A page's sentence for a failed action, with the translated reason in `{{reason}}`. */
export function actionError(
  t: TFunction,
  action: string,
  e: unknown,
  overrides: string[] = [],
): string {
  return t(`errors:action.${action}`, { reason: errorReason(t, e, overrides) });
}

/**
 * A failed action, or a fixed text key, kept as data so the sentence is
 * translated when it renders and follows a language switch; a translated
 * string in state would stay in the old language.
 */
export type Failure = { action: string; cause: unknown; overrides?: string[] } | { key: string };

export function failureText(t: TFunction, failure: Failure | null): string | null {
  if (!failure) return null;
  if ('key' in failure) return t(failure.key);
  return actionError(t, failure.action, failure.cause, failure.overrides);
}
