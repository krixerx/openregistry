// @vitest-environment happy-dom
import { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import '../../i18n';
import { InvalidDefinition, parseDefinition } from './definition';
import { applyChange, completion, initialInputs, type Inputs, type TableRow } from './values';
import SchemaForm from './SchemaForm';

/** A tabbed form using the 3.5 keys: filled, locked and following cells, lines, swap. */
function raw(): Record<string, unknown> {
  const joint = { field: 'coOwnerDeclared', in: ['yes'] };
  return {
    version: 1,
    form: 'rowfill',
    process: 'p',
    i18n: 'rowfill',
    markRequired: true,
    intro: { edit: 'intro.edit', readOnly: 'intro.readOnly' },
    layout: {
      type: 'tabs',
      sections: [
        {
          id: 'parents',
          title: 'tabs.parents',
          fields: ['count', 'deliveryDate', 'coOwnerDeclared', 'ownerSurname', 'coOwnerSurname'],
        },
        { id: 'children', title: 'tabs.children', fields: ['children'] },
      ],
    },
    fields: [
      { name: 'count', label: 'f.count', type: 'number', min: 1, max: 3, default: '1' },
      { name: 'deliveryDate', label: 'f.date', type: 'date', requiredMessage: 'e.date' },
      {
        name: 'coOwnerDeclared',
        label: 'f.coOwnerDeclared',
        type: 'radio',
        options: [
          { value: 'yes', label: 'o.yes' },
          { value: 'no', label: 'o.no' },
        ],
      },
      { name: 'ownerSurname', label: 'f.ownerSurname', type: 'text' },
      { name: 'coOwnerSurname', label: 'f.coOwnerSurname', type: 'text' },
      {
        name: 'children',
        label: 't.legend',
        type: 'rows',
        hint: 't.hint',
        table: {
          legend: 't.legend',
          add: 't.add',
          removeAria: 't.remove',
          minRows: 1,
          maxRows: 3,
          countFrom: 'count',
          display: 'tabs',
          itemTitle: 't.item',
          legendHidden: true,
          singleRowPlain: true,
          rowNotices: [
            { text: 't.inactive', tone: 'info', when: { column: 'status', in: ['inactive'] } },
          ],
          lines: [['status'], ['first', 'second'], ['date', 'time'], ['weeks']],
          swap: { columns: ['first', 'second'], label: 't.swap' },
          columns: [
            {
              name: 'status',
              type: 'radio',
              label: 'c.status',
              default: 'active',
              options: [
                { value: 'active', label: 'o.active' },
                { value: 'inactive', label: 'o.inactive' },
              ],
            },
            {
              name: 'first',
              label: 'c.first',
              fillFrom: [{ field: 'coOwnerSurname', when: joint }, { field: 'ownerSurname' }],
              followFirst: true,
            },
            {
              name: 'second',
              label: 'c.second',
              fillFrom: [{ field: 'ownerSurname' }],
              followFirst: true,
            },
            {
              name: 'date',
              type: 'date',
              label: 'c.date',
              fillFrom: [{ field: 'deliveryDate' }],
              lockFirst: true,
              followFirst: true,
              notBeforePrevious: { message: 'e.dateOrder' },
            },
            {
              name: 'time',
              type: 'time',
              label: 'c.time',
              notBeforePrevious: { message: 'e.timeOrder', sameAs: 'date' },
            },
            {
              name: 'weeks',
              type: 'number',
              label: 'c.weeks',
              min: 22,
              max: 42,
              rangeMessage: 'e.weeks',
              followFirst: true,
            },
          ],
          requiredMessage: 'e.required',
          incompleteMessage: 'e.incomplete',
          formatMessage: 'e.format',
        },
      },
    ],
    notices: [{ text: 'n.late', tone: 'info', placement: 'afterActions' }],
    actions: [
      {
        id: 'submit',
        label: 'a.submit',
        workingLabel: 'a.working',
        complete: {
          deliveryDate: { field: 'deliveryDate', type: 'String' },
          children: { field: 'children', type: 'Json' },
        },
      },
    ],
  };
}

const def = () => parseDefinition(raw(), 'rowfill');
const rows = (inputs: Inputs) => inputs.children as TableRow[];

describe('filled and following row cells (3.5)', () => {
  it('fills the first row from the matching field and later rows from the first', () => {
    const d = def();
    let inputs = initialInputs(d, { count: 2, coOwnerDeclared: 'yes' }, (k) => k);
    inputs = applyChange(d, inputs, 'coOwnerSurname', 'Perez');
    inputs = applyChange(d, inputs, 'ownerSurname', 'Rosas');
    inputs = applyChange(d, inputs, 'deliveryDate', '2026-01-07');
    expect(rows(inputs).map((r) => [r.first, r.second, r.date])).toEqual([
      ['Perez', 'Rosas', '2026-01-07'],
      ['Perez', 'Rosas', '2026-01-07'],
    ]);
    // Without a co-owner the first surname now comes from the owner.
    inputs = applyChange(d, inputs, 'coOwnerDeclared', 'no');
    expect(rows(inputs).map((r) => r.first)).toEqual(['Rosas', 'Rosas']);
  });

  it("keeps the user's own text, and a swap on the first row reaches untouched later rows", () => {
    const d = def();
    let inputs = initialInputs(d, { count: 3, coOwnerDeclared: 'yes' }, (k) => k);
    inputs = applyChange(d, inputs, 'coOwnerSurname', 'Perez');
    inputs = applyChange(d, inputs, 'ownerSurname', 'Rosas');
    const own = rows(inputs).map((r, i) => (i === 2 ? { ...r, first: 'Lopez' } : r));
    inputs = applyChange(d, inputs, 'children', own);
    const swapped = rows(inputs).map((r, i) =>
      i === 0 ? { ...r, first: r.second, second: r.first } : r,
    );
    inputs = applyChange(d, inputs, 'children', swapped);
    expect(rows(inputs).map((r) => [r.first, r.second])).toEqual([
      ['Rosas', 'Perez'],
      ['Rosas', 'Perez'],
      ['Lopez', 'Perez'],
    ]);
    // A new row (the count grows) starts at the first row's values.
    let two = initialInputs(d, { count: 1 }, (k) => k);
    two = applyChange(d, two, 'children', [{ ...rows(two)[0], weeks: '38' }]);
    two = applyChange(d, two, 'count', '2');
    expect(rows(two)[1].weeks).toBe('38');
  });

  it('keeps a locked cell equal to its source, also over a stale value', () => {
    const d = def();
    const inputs = initialInputs(
      d,
      { deliveryDate: '2026-01-07', children: [{ date: '2025-12-31' }] },
      (k) => k,
    );
    expect(rows(inputs)[0].date).toBe('2026-01-07');
  });

  const child = (over: Partial<TableRow>): TableRow => ({
    status: 'active',
    first: 'Perez',
    second: 'Rosas',
    date: '2026-01-07',
    time: '08:30',
    weeks: '39',
    ...over,
  });
  const errorsOf = (children: TableRow[]) => {
    const d = def();
    const result = completion(d, d.actions[0], { deliveryDate: '2026-01-07', children });
    return 'errors' in result ? result.errors.map((e) => [e.key, e.values]) : [];
  };

  it('refuses a time before the previous row on the same date, and an earlier date', () => {
    expect(errorsOf([child({}), child({ time: '08:29' })])).toEqual([
      ['e.timeOrder', { index: '2', previous: '1' }],
    ]);
    expect(errorsOf([child({}), child({ date: '2026-01-08', time: '00:05' })])).toEqual([]);
    expect(errorsOf([child({}), child({ date: '2026-01-06' })])).toEqual([
      ['e.dateOrder', { index: '2', previous: '1' }],
    ]);
  });

  it("uses a column's own range message", () => {
    expect(errorsOf([child({ weeks: '43' })])[0][0]).toBe('e.weeks');
    expect(errorsOf([child({ time: '25:00' })])[0][0]).toBe('e.format');
  });

  it("uses a date or time column's own range message", () => {
    const d = def();
    const columns = d.fields[5].table!.columns;
    columns.find((c) => c.name === 'time')!.rangeMessage = 'e.time';
    const result = completion(d, d.actions[0], {
      deliveryDate: '2026-01-07',
      children: [child({ time: '25:00' })],
    });
    expect('errors' in result && result.errors[0].key).toBe('e.time');
    const r = raw();
    const cols = (r.fields as { table: { columns: Record<string, unknown>[] } }[])[5].table.columns;
    cols[3].rangeMessage = 'e.date';
    expect(parseDefinition(r, 'rowfill').fields[5].table!.columns[3].rangeMessage).toBe('e.date');
  });

  it.each<[string, (t: Record<string, unknown>, c: Record<string, unknown>[]) => void]>([
    ['lockFirst without fillFrom', (_t, c) => (c[4].lockFirst = true)],
    ['notBeforePrevious on a number', (_t, c) => (c[5].notBeforePrevious = { message: 'e.x' })],
    ['fillFrom naming no field', (_t, c) => (c[1].fillFrom = [{ field: 'nobody' }])],
    ['lines missing a column', (t) => (t.lines = [['status'], ['first', 'second'], ['date']])],
    [
      'lines out of order',
      (t) => (t.lines = [['first', 'status', 'second', 'date', 'time', 'weeks']]),
    ],
    ['swap of columns on two lines', (t) => (t.swap = { columns: ['second', 'date'], label: 'x' })],
    ['legendHidden not true', (t) => (t.legendHidden = 'yes')],
    ['rangeMessage on a text column', (_t, c) => (c[1].rangeMessage = 'e.x')],
  ])('refuses %s', (_name, mutate) => {
    const r = raw();
    const table = (r.fields as { table?: Record<string, unknown> }[])[5].table!;
    mutate(table, table.columns as Record<string, unknown>[]);
    expect(() => parseDefinition(r, 'rowfill')).toThrow(InvalidDefinition);
  });
});

describe('entry tabs on screen (3.5)', () => {
  let container: HTMLDivElement;
  let root: Root;

  beforeEach(() => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => new Response(JSON.stringify(raw()), { status: 200 })),
    );
    container = document.createElement('div');
    document.body.appendChild(container);
    root = createRoot(container);
  });

  afterEach(() => {
    act(() => root.unmount());
    container.remove();
    vi.unstubAllGlobals();
  });

  async function draw(data: Record<string, unknown>) {
    await act(async () => {
      root.render(
        <SchemaForm
          definition={parseDefinition(raw(), 'rowfill')}
          data={data}
          onComplete={vi.fn()}
          submitting={false}
          task={{ id: 't', name: 'n' } as never}
        />,
      );
    });
    await act(async () => {});
  }

  it('draws one row plainly, with lines, a swap button, a locked first date and required marks', async () => {
    await draw({ deliveryDate: '2026-01-07', ownerSurname: 'Rosas', coOwnerSurname: 'Perez' });
    const group = container.querySelector('.row-tabs')!;
    expect(group.querySelector('legend')!.className).toBe('sr-only');
    expect(group.querySelector('.row-tab-title')).toBeNull();
    expect(group.querySelector('.field-hint')).toBeNull();
    expect(group.querySelectorAll('.row-tab-line')).toHaveLength(4);
    const swap = group.querySelector<HTMLButtonElement>('.btn-swap')!;
    expect(swap.getAttribute('aria-label')).toBe('t.swap');
    const texts = () =>
      [...group.querySelectorAll<HTMLInputElement>('input[type="text"]:not([inputmode])')].map(
        (i) => i.value,
      );
    expect(texts()).toEqual(['Perez', 'Rosas']);
    act(() => swap.click());
    expect(texts()).toEqual(['Rosas', 'Perez']);
    expect(group.querySelector<HTMLInputElement>('input[type="date"]')!.disabled).toBe(true);
    // The date field and every non-optional column are marked; the optional text fields not.
    expect(container.querySelectorAll('.field-required').length).toBeGreaterThan(4);
    const notice = container.querySelector('.form-notice')!;
    expect(notice.previousElementSibling?.classList.contains('form-actions')).toBe(true);
  });

  it('draws item titles and the hint with several rows, and a row notice for a inactive row', async () => {
    await draw({ count: 2, children: [{ status: 'active' }, { status: 'inactive' }] });
    expect(container.querySelectorAll('.row-tab-title')).toHaveLength(2);
    expect(container.querySelector('.row-tabs .field-hint')).not.toBeNull();
    const notices = container.querySelectorAll('.row-tab-notice');
    expect(notices).toHaveLength(1);
    expect(notices[0].closest('.row-tab-panel')!.hasAttribute('hidden')).toBe(true);
  });
});
