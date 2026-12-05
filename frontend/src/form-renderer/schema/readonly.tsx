import type { TFunction } from 'i18next';
import type { Field } from './definition';
import type { InputValue } from './values';
import { packDate } from '../../i18n/dateFormat';

/** Field types a read-only form shows as one line of text instead of a disabled control. */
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

/** Whether a read-only form shows this field as `label – value` text. */
export function readOnlyAsText(field: Field): boolean {
  return SCALAR_TYPES.has(field.type);
}

/**
 * The answer as text: a radio shows only the chosen option's label (no dots),
 * a checkbox Yes or No, a date in the catalog format, anything else its value;
 * an empty answer is `—`.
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

/**
 * A submitted answer on a read-only form: the label on the left, the answer on
 * the right, the same for every scalar field type, so a radio no longer shows
 * all its options with disabled dots.
 */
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
