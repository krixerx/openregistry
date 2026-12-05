// @vitest-environment happy-dom
import { act } from 'react';
import { createRoot } from 'react-dom/client';
import { describe, expect, it } from 'vitest';
import type { TFunction } from 'i18next';
import { parseDefinition } from './definition';
import PrintDocumentView from './PrintDocument';

const t = ((key: string, o?: Record<string, unknown>) =>
  o?.caseNumber ? `${key}:${String(o.caseNumber)}` : key) as unknown as TFunction;

const raw = {
  version: 1,
  form: 'decl',
  process: 'p',
  i18n: 'decl',
  intro: { edit: 'i.e', readOnly: 'i.r' },
  fields: [
    { name: 'when', label: 'f.when', type: 'date' },
    {
      name: 'kind',
      label: 'f.kind',
      type: 'radio',
      options: [
        { value: 'single', label: 'o.single' },
        { value: 'multiple', label: 'o.multiple' },
      ],
    },
    {
      name: 'kids',
      label: 'f.kids',
      type: 'rows',
      table: {
        legend: 't.legend',
        add: 't.add',
        removeAria: 't.remove',
        minRows: 1,
        columns: [{ name: 'firstName', label: 'c.firstName' }],
        requiredMessage: 'e.req',
        incompleteMessage: 'e.inc',
        formatMessage: 'e.fmt',
      },
    },
  ],
  actions: [
    { id: 'print', label: 'a.print', kind: 'print' },
    {
      id: 'submit',
      label: 'a.submit',
      workingLabel: 'a.working',
      complete: { kind: { field: 'kind', type: 'String' } },
    },
  ],
  printDocument: {
    header: { lines: ['h.rep'], title: 'h.title', note: 'h.note' },
    sections: [
      {
        title: 's.details',
        rows: [
          {
            cells: [
              { value: 'when', caption: 'c.when' },
              { choice: 'kind', caption: 'c.kind' },
            ],
          },
          {
            cells: [
              {
                table: 'kids',
                numbered: true,
                columns: [{ column: 'firstName', caption: 'c.name' }],
              },
            ],
          },
        ],
      },
    ],
    footer: ['f.kept'],
  },
};

describe('print document', () => {
  it('prints one numbered row per entry, dates as dd/mm/yyyy and only the chosen option as text', async () => {
    const def = parseDefinition(raw, 'decl');
    const el = document.createElement('div');
    await act(async () => {
      createRoot(el).render(
        <PrintDocumentView
          doc={def.printDocument!}
          fields={def.fields}
          values={{
            when: '2026-11-26',
            kind: 'multiple',
            caseNumber: 'ER1808',
            kids: [
              { firstName: 'Ana' },
              { firstName: 'Luis' },
              { firstName: 'Eva' },
              { firstName: 'Leo' },
              { firstName: 'Mia' },
            ],
          }}
          t={t}
        />,
      );
    });
    expect(el.textContent).toContain('26/11/2026');
    expect(el.textContent).toContain('o.multiple');
    expect(el.textContent).not.toContain('o.single');
    expect(el.textContent).not.toContain('☒');
    expect(el.textContent).toContain('h.note:ER1808');
    expect(el.querySelectorAll('.pd-table tbody tr')).toHaveLength(5);
  });

  const refuse = (mutate: (doc: typeof raw.printDocument) => void, message: RegExp) => {
    const bad = structuredClone(raw);
    mutate(bad.printDocument);
    expect(() => parseDefinition(bad, 'decl')).toThrow(message);
  };
  const cells = (doc: typeof raw.printDocument) => doc.sections[0].rows[0].cells as unknown[];
  const tableCell = (doc: typeof raw.printDocument) =>
    doc.sections[0].rows[1].cells[0] as Record<string, unknown>;

  it('refuses a table that names a column the rows field lacks', () => {
    refuse((d) => {
      tableCell(d).columns = [{ column: 'nope', caption: 'c' }];
    }, /no column/);
  });

  it('refuses a table that names no rows field', () => {
    refuse((d) => {
      tableCell(d).table = 'kind';
    }, /names no rows field/);
  });

  it('refuses an unknown key in the header, a section, a row, a cell and a table column', () => {
    refuse((d) => Object.assign(d.header, { extra: 1 }), /unknown key 'extra'/);
    refuse((d) => Object.assign(d.sections[0], { extra: 1 }), /unknown key 'extra'/);
    refuse((d) => Object.assign(d.sections[0].rows[0], { extra: 1 }), /unknown key 'extra'/);
    refuse((d) => Object.assign(cells(d)[0] as object, { extra: 1 }), /unknown key 'extra'/);
    refuse(
      (d) => Object.assign((tableCell(d).columns as object[])[0], { extra: 1 }),
      /unknown key 'extra'/,
    );
  });

  it('refuses missing or empty rows, cells and columns', () => {
    refuse((d) => Reflect.deleteProperty(d.sections[0], 'rows'), /rows must not be empty/);
    refuse((d) => {
      d.sections[0].rows = [];
    }, /rows must not be empty/);
    refuse(
      (d) => Reflect.deleteProperty(d.sections[0].rows[0], 'cells'),
      /cells must not be empty/,
    );
    refuse((d) => {
      (d.sections[0].rows[0] as { cells: unknown[] }).cells = [];
    }, /cells must not be empty/);
    refuse((d) => Reflect.deleteProperty(tableCell(d), 'columns'), /columns must not be empty/);
    refuse((d) => {
      tableCell(d).columns = [];
    }, /columns must not be empty/);
  });

  it('refuses a choice on a field that is no radio and has no options', () => {
    refuse((d) => {
      cells(d)[1] = { choice: 'when' };
    }, /no radio field/);
  });

  it('refuses a span outside 1 to 4', () => {
    refuse((d) => {
      cells(d)[0] = { value: 'when', span: 5 };
    }, /span/);
  });

  it('refuses a span on a table cell', () => {
    refuse((d) => {
      tableCell(d).span = 2;
    }, /unknown key 'span'/);
  });

  it('refuses a numbered flag that is not a boolean', () => {
    refuse((d) => {
      tableCell(d).numbered = 'yes';
    }, /numbered must be a boolean/);
  });
});
