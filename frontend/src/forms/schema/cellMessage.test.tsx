// @vitest-environment happy-dom
import { act } from 'react';
import { createRoot } from 'react-dom/client';
import { describe, expect, it } from 'vitest';
import type { TFunction } from 'i18next';
import type { Column } from './definition';
import { ColumnInput } from './fields';

const t = ((key: string) => key) as unknown as TFunction;
const weeks = {
  name: 'durationWeeks',
  type: 'number',
  label: 'c.weeks',
  min: 22,
  max: 42,
  rangeMessage: 'e.weeksRange',
} as unknown as Column;

async function draw(value: string) {
  const el = document.createElement('div');
  await act(async () => {
    createRoot(el).render(
      <ColumnInput
        column={weeks}
        row={{ durationWeeks: value }}
        rowIndex={0}
        onChange={() => {}}
        readOnly={false}
        labelled
        t={t}
      />,
    );
  });
  return el;
}

describe('a row cell out of its range', () => {
  it("shows the column's own message under the cell at once", async () => {
    expect((await draw('89')).querySelector('.field-message')?.textContent).toBe('e.weeksRange');
  });

  it('shows nothing for a value in range or an empty cell', async () => {
    expect((await draw('39')).querySelector('.field-message')).toBeNull();
    expect((await draw('')).querySelector('.field-message')).toBeNull();
  });
});
