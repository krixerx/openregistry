// @vitest-environment happy-dom
import { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import '../../i18n';
import { InvalidDefinition, parseDefinition } from './definition';
import { applyChange, completion, initialInputs, sectionErrors, type TableRow } from './values';
import SchemaForm from './SchemaForm';

function raw(): Record<string, unknown> {
  return {
    version: 1,
    form: 'tabbed',
    process: 'p',
    i18n: 'tabbed',
    intro: { edit: 'intro.edit', readOnly: 'intro.readOnly' },
    layout: {
      type: 'tabs',
      sections: [
        { id: 'office', title: 'tabs.office', fields: ['office', 'numberOfEntries'] },
        {
          id: 'co-owner',
          title: 'tabs.coOwner',
          fields: ['coOwnerCode'],
          when: { field: 'office', notIn: ['none'] },
        },
        { id: 'entries', title: 'tabs.entries', fields: ['entries'] },
      ],
    },
    fields: [
      { name: 'office', label: 'f.office', type: 'text', requiredMessage: 'e.office' },
      {
        name: 'numberOfEntries',
        label: 'f.count',
        type: 'number',
        min: 1,
        max: 5,
        default: '1',
        rangeMessage: 'e.count',
      },
      {
        name: 'coOwnerCode',
        label: 'f.coOwnerCode',
        type: 'text',
        requiredMessage: 'e.coOwnerCode',
      },
      {
        name: 'entries',
        label: 'f.entries',
        type: 'rows',
        table: {
          legend: 't.legend',
          add: 't.add',
          removeAria: 't.remove',
          minRows: 1,
          maxRows: 5,
          countFrom: 'numberOfEntries',
          display: 'tabs',
          itemTitle: 't.item',
          columns: [{ name: 'firstName', label: 'c.firstName' }],
          requiredMessage: 'e.entryRequired',
          incompleteMessage: 'e.entryIncomplete',
          formatMessage: 'e.entryFormat',
        },
      },
    ],
    actions: [
      {
        id: 'submit',
        label: 'a.submit',
        workingLabel: 'a.working',
        complete: {
          office: { field: 'office', type: 'String' },
          numberOfEntries: { field: 'numberOfEntries', type: 'Integer' },
          coOwnerCode: { field: 'coOwnerCode', type: 'String' },
          entries: { field: 'entries', type: 'Json' },
        },
      },
    ],
  };
}

const def = () => parseDefinition(raw(), 'tabbed');

describe('layout and countFrom rows', () => {
  it('checks one section for Next and every section on submit', () => {
    const d = def();
    const inputs = { ...initialInputs(d, {}, (k) => k), office: '' };
    expect(sectionErrors(d, 'office', inputs).map((e) => e.key)).toEqual(['e.office']);
    expect(sectionErrors(d, 'co-owner', { ...inputs, office: 'H' }).map((e) => e.key)).toEqual([
      'e.coOwnerCode',
    ]);
    const all = completion(d, d.actions[0], inputs);
    expect('errors' in all && all.errors.map((e) => e.key)).toEqual([
      'e.office',
      'e.coOwnerCode',
      'e.entryIncomplete',
    ]);
  });

  it('hides a section with its fields: not checked, sent empty', () => {
    const d = def();
    const inputs = {
      ...initialInputs(d, {}, (k) => k),
      office: 'none',
      coOwnerCode: 'stale',
      entries: [{ firstName: 'Ana' }],
    };
    expect(completion(d, d.actions[0], inputs)).toMatchObject({
      variables: { coOwnerCode: { value: '' } },
    });
  });

  it('sizes the rows to the count field, clamped to maxRows, and keeps empty rows to refuse them', () => {
    const d = def();
    let inputs = initialInputs(d, { numberOfEntries: 2 }, (k) => k);
    expect(inputs.entries).toHaveLength(2);
    inputs = applyChange(d, inputs, 'numberOfEntries', '9');
    expect(inputs.entries).toHaveLength(5);
    inputs = applyChange(d, inputs, 'numberOfEntries', '');
    expect(inputs.entries).toHaveLength(5);
    inputs = applyChange(d, inputs, 'numberOfEntries', '1');
    expect((inputs.entries as TableRow[]).length).toBe(1);
  });

  it.each<[string, (r: Record<string, unknown>) => void]>([
    [
      'lines missing a field of the section',
      (r) =>
        ((r.layout as { sections: Record<string, unknown>[] }).sections[0].lines = [['office']]),
    ],
    [
      'lines out of order',
      (r) =>
        ((r.layout as { sections: Record<string, unknown>[] }).sections[0].lines = [
          ['numberOfEntries', 'office'],
        ]),
    ],
    [
      'a line of four fields',
      (r) =>
        ((r.layout as { sections: Record<string, unknown>[] }).sections[0].lines = [
          ['office', 'numberOfEntries', 'office', 'numberOfEntries'],
        ]),
    ],
    [
      'a field in no section',
      (r) => ((r.layout as { sections: { fields: string[] }[] }).sections[0].fields = ['office']),
    ],
    [
      'a field in two sections',
      (r) => (r.layout as { sections: { fields: string[] }[] }).sections[2].fields.push('office'),
    ],
    [
      'a section reading its own field',
      (r) =>
        ((r.layout as { sections: Record<string, unknown>[] }).sections[1].when = {
          field: 'coOwnerCode',
          empty: true,
        }),
    ],
    ['another layout type', (r) => ((r.layout as Record<string, unknown>).type = 'wizard')],
    [
      'countFrom on a text field',
      (r) =>
        (((r.fields as Record<string, unknown>[])[3].table as Record<string, unknown>).countFrom =
          'office'),
    ],
    [
      'row tabs without item title',
      (r) =>
        delete ((r.fields as Record<string, unknown>[])[3].table as Record<string, unknown>)
          .itemTitle,
    ],
    [
      'countFrom without maxRows',
      (r) =>
        delete ((r.fields as Record<string, unknown>[])[3].table as Record<string, unknown>)
          .maxRows,
    ],
  ])('refuses %s', (_, mutate) => {
    const r = raw();
    mutate(r);
    expect(() => parseDefinition(r, 'tabbed')).toThrow(InvalidDefinition);
  });
});

describe('a tabbed form on screen', () => {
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

  async function draw(onComplete = vi.fn()) {
    await act(async () => {
      root.render(
        <SchemaForm
          formId="tabbed"
          data={{ numberOfEntries: 2 }}
          onComplete={onComplete}
          submitting={false}
          task={{ id: 't', name: 'n' } as never}
        />,
      );
    });
    await act(async () => {});
    return onComplete;
  }

  const tabs = () => [
    ...container.querySelectorAll<HTMLButtonElement>('.form-tabs > [role="tab"]'),
  ];
  const outerTabs = () => tabs().filter((b) => !b.closest('.form-tabs-inner'));
  const button = (text: string) =>
    [...container.querySelectorAll<HTMLButtonElement>('button')].find(
      (b) => b.textContent === text,
    )!;

  it('draws one tab per shown section, one inner tab per entry, and keyboard moves between tabs', async () => {
    await draw();
    expect(outerTabs().map((b) => b.getAttribute('aria-selected'))).toEqual([
      'true',
      'false',
      'false',
    ]);
    const panel = container.querySelector(`#${outerTabs()[0].getAttribute('aria-controls')}`)!;
    expect(panel.getAttribute('role')).toBe('tabpanel');
    expect(panel.hasAttribute('hidden')).toBe(false);
    expect(container.querySelectorAll('.form-tabs-inner [role="tab"]')).toHaveLength(2);
    act(() => {
      outerTabs()[0].dispatchEvent(
        new KeyboardEvent('keydown', { key: 'ArrowRight', bubbles: true }),
      );
    });
    expect(outerTabs()[1].getAttribute('aria-selected')).toBe('true');
    act(() => {
      outerTabs()[1].dispatchEvent(new KeyboardEvent('keydown', { key: 'End', bubbles: true }));
    });
    expect(outerTabs()[2].getAttribute('aria-selected')).toBe('true');
  });

  it('Next stays on a tab with a refused field and moves on once it is filled', async () => {
    await draw();
    act(() => button('Next').click());
    expect(outerTabs()[0].getAttribute('aria-selected')).toBe('true');
    expect(outerTabs()[0].classList.contains('is-invalid')).toBe(true);
    const input = container.querySelector<HTMLInputElement>('input[type="text"]')!;
    act(() => {
      const setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!;
      setter.call(input, 'Office');
      input.dispatchEvent(new Event('input', { bubbles: true }));
    });
    act(() => button('Next').click());
    expect(outerTabs()[1].getAttribute('aria-selected')).toBe('true');
  });

  it('draws a section line side by side in equal columns', async () => {
    const r = raw();
    (r.layout as { sections: Record<string, unknown>[] }).sections[0].lines = [
      ['office', 'numberOfEntries'],
    ];
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => new Response(JSON.stringify(r), { status: 200 })),
    );
    await draw();
    const line = container.querySelector<HTMLElement>('.form-line')!;
    expect(line.style.gridTemplateColumns).toBe('repeat(2, minmax(0, 1fr))');
    expect(line.querySelectorAll('.form-line-cell input')).toHaveLength(2);
  });

  it('submit jumps to the first tab holding a refused field', async () => {
    const onComplete = await draw();
    act(() => outerTabs()[2].click());
    act(() => button('a.submit').click());
    expect(onComplete).not.toHaveBeenCalled();
    expect(outerTabs()[0].getAttribute('aria-selected')).toBe('true');
  });
});
