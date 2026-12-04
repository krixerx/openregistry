import { afterEach, describe, expect, it } from 'vitest';
import type { TFunction } from 'i18next';
import type { Field } from './definition';
import { setDateFormat } from '../../i18n/dateFormat';
import { answerText, readOnlyAsText } from './readonly';

const t = ((key: string) => `t:${key}`) as unknown as TFunction;
const radio = {
  name: 'pregnancy',
  label: 'f.pregnancy',
  type: 'radio',
  options: [
    { value: 'single', label: 'f.single' },
    { value: 'multiple', label: 'f.multiple' },
  ],
} as unknown as Field;

describe('read-only answers', () => {
  it('shows only the chosen radio option, as text', () => {
    expect(answerText(radio, 'multiple', t)).toBe('t:f.multiple');
  });

  it('shows the label of a coded text answer, like marital status', () => {
    const status = {
      name: 'status',
      label: 'f.status',
      type: 'text',
      readOnly: true,
      options: [{ value: 'married', label: 'f.married' }],
    } as unknown as Field;
    expect(answerText(status, 'married', t)).toBe('t:f.married');
    expect(answerText(status, 'other', t)).toBe('other');
  });

  it('shows a checkbox as Yes or No and an empty answer as a dash', () => {
    const box = { name: 'ok', label: 'f.ok', type: 'checkbox' } as unknown as Field;
    expect(answerText(box, 'true', t)).toBe('t:common:answer.yes');
    expect(answerText(box, 'false', t)).toBe('t:common:answer.no');
    const text = { name: 'n', label: 'f.n', type: 'text' } as unknown as Field;
    expect(answerText(text, '  ', t)).toBe('—');
    expect(answerText(text, 'Ana', t)).toBe('Ana');
  });

  it('keeps lists, files and rows as their own views', () => {
    for (const type of ['rows', 'file', 'contacts', 'display']) {
      expect(readOnlyAsText({ name: 'x', label: 'x', type } as unknown as Field)).toBe(false);
    }
    expect(readOnlyAsText(radio)).toBe(true);
  });

  it('shows a date in the catalog format, the value stays ISO', () => {
    setDateFormat('dd/mm/yyyy');
    const date = { name: 'd', label: 'f.d', type: 'date' } as unknown as Field;
    expect(answerText(date, '2026-01-07', t)).toBe('07/01/2026');
  });

  afterEach(() => setDateFormat(null));
});
