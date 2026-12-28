import type { TFunction } from 'i18next';
import type { Field } from './definition';
import type { InputValue } from './values';
import { packDate } from '../../i18n/dateFormat';

/** Shown as a line of text instead of a disabled input. */
const SCALAR_TYPES = new Set([
  'text',
  'textarea',
  'number',
  'email',
  'select',
  'date',
  'time',
  'radio',
  'checkbox',
]);

export function readOnlyAsText(field: Field): boolean {
  return SCALAR_TYPES.has(field.type);
}

/**
 * A choice as its label, a checkbox as Yes or No, a date in the catalog's format; `—` when empty.
 */
export function answerText(field: Field, value: InputValue, t: TFunction): string {
  if (field.type === 'checkbox')
    return t(value === 'true' ? 'common:answer.yes' : 'common:answer.no');
  const text = value === null || value === undefined ? '' : String(value).trim();
  if (text === '') return '—';
  if (field.type === 'radio' || field.options) {
    const option = field.options?.find((o) => o.value === text);
    return option ? t(option.label) : text;
  }
  if (field.type === 'date') return packDate(text);
  return text;
}

/** The label and the answer side by side, the same for every simple type. */
export function ReadOnlyAnswer({
  field,
  value,
  t,
}: {
  field: Field;
  value: InputValue;
  t: TFunction;
}) {
  return (
    <div className="field-readonly">
      <span className="field-readonly-label">{t(field.label)}</span>
      <span className="field-readonly-value">{answerText(field, value, t)}</span>
    </div>
  );
}
