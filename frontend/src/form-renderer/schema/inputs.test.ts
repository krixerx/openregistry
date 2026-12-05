import { describe, expect, it } from 'vitest';
import { InvalidDefinition, parseDefinition } from './definition';
import { completion, initialInputs, isIsoDate, today, type Inputs } from './values';

function raw(): Record<string, unknown> {
  return {
    version: 1,
    form: 'typed',
    process: 'p',
    i18n: 'typed',
    intro: { edit: 'i.e', readOnly: 'i.r' },
    fields: [
      {
        name: 'deliveryDate',
        label: 'f.date',
        type: 'date',
        max: 'today',
        requiredMessage: 'e.dateRequired',
        rangeMessage: 'e.dateRange',
      },
      {
        name: 'deliveryTime',
        label: 'f.time',
        type: 'time',
        requiredMessage: 'e.timeRequired',
        rangeMessage: 'e.timeRange',
      },
      { name: 'acta', label: 'f.acta', type: 'checkbox', requiredMessage: 'e.acta' },
      {
        name: 'entries',
        label: 'f.entries',
        type: 'rows',
        table: {
          legend: 't.legend',
          add: 't.add',
          removeAria: 't.remove',
          minRows: 1,
          orderColumn: 'order',
          columns: [
            {
              name: 'rowStatus',
              type: 'radio',
              label: 'c.status',
              default: 'active',
              options: [
                { value: 'active', label: 'o.active' },
                { value: 'inactive', label: 'o.inactive' },
              ],
            },
            {
              name: 'firstName',
              label: 'c.firstName',
              when: { column: 'rowStatus', in: ['active'] },
            },
            { name: 'eventDate', type: 'date', label: 'c.date', max: 'today' },
            { name: 'eventTime', type: 'time', label: 'c.time' },
            { name: 'weightGrams', type: 'number', label: 'c.weight', min: 400, max: 9000 },
            {
              name: 'heightCm',
              type: 'number',
              label: 'c.height',
              min: 20,
              max: 70,
              decimal: true,
              optional: true,
            },
            {
              name: 'sex',
              type: 'select',
              label: 'c.sex',
              options: [
                { value: 'female', label: 'o.female' },
                { value: 'male', label: 'o.male' },
              ],
            },
          ],
          requiredMessage: 'e.entryRequired',
          incompleteMessage: 'e.entryIncomplete',
          formatMessage: 'e.entryFormat',
        },
      },
    ],
    actions: [
      {
        id: 'submit',
        label: 'a.s',
        workingLabel: 'a.w',
        complete: {
          deliveryDate: { field: 'deliveryDate', type: 'String' },
          deliveryTime: { field: 'deliveryTime', type: 'String' },
          acta: { field: 'acta', type: 'Boolean' },
          entries: { field: 'entries', type: 'Json' },
        },
      },
    ],
  };
}

const NOW = new Date(2026, 11, 10, 12, 0);
const def = () => parseDefinition(raw(), 'typed');
const row = (change: Record<string, string> = {}) => ({
  rowStatus: 'active',
  firstName: 'Ana',
  eventDate: '2026-12-07',
  eventTime: '08:30',
  weightGrams: '3250',
  heightCm: '',
  sex: 'female',
  ...change,
});
const valid = (change: Inputs = {}): Inputs => ({
  deliveryDate: '2026-12-07',
  deliveryTime: '08:30',
  acta: 'true',
  entries: [row()],
  ...change,
});
const submit = (inputs: Inputs) => completion(def(), def().actions[0], inputs, {}, NOW);
const keys = (inputs: Inputs) => {
  const r = submit(inputs);
  return 'errors' in r ? r.errors.map((e) => e.key) : [];
};

describe('date, time and checkbox fields', () => {
  it('sends dates and times as typed and a checkbox as a Boolean', () => {
    expect(submit(valid())).toMatchObject({
      variables: {
        deliveryDate: { value: '2026-12-07', type: 'String' },
        deliveryTime: { value: '08:30', type: 'String' },
        acta: { value: true, type: 'Boolean' },
      },
    });
    expect(submit(valid({ acta: 'false' }))).toEqual({
      errors: [{ field: 'acta', key: 'e.acta' }],
    });
  });

  it('refuses an empty, impossible or future date and a time outside 00:00–23:59', () => {
    expect(keys(valid({ deliveryDate: '' }))).toEqual(['e.dateRequired']);
    expect(keys(valid({ deliveryDate: '2026-02-30' }))).toEqual(['e.dateRange']);
    expect(keys(valid({ deliveryDate: '2026-12-11' }))).toEqual(['e.dateRange']);
    expect(keys(valid({ deliveryDate: '2026-12-10' }))).toEqual([]);
    expect(keys(valid({ deliveryTime: '24:00' }))).toEqual(['e.timeRange']);
  });

  it('starts a checkbox from a Boolean variable', () => {
    expect(initialInputs(def(), { acta: true }, (k) => k).acta).toBe('true');
    expect(initialInputs(def(), {}, (k) => k).acta).toBe('false');
  });

  it('matches the engine rules for isoDate and today', () => {
    expect(isIsoDate('2028-02-29')).toBe(true);
    expect(isIsoDate('2026-02-29')).toBe(false);
    expect(isIsoDate('07/12/2026')).toBe(false);
    expect(today(new Date(2026, 0, 5, 23, 59))).toBe('2026-01-05');
  });
});

describe('typed row columns', () => {
  it('sends numbers as numbers, the row order, and an empty optional column as null', () => {
    expect(submit(valid())).toMatchObject({
      variables: {
        entries: {
          value: JSON.stringify([
            {
              order: 1,
              rowStatus: 'active',
              firstName: 'Ana',
              eventDate: '2026-12-07',
              eventTime: '08:30',
              weightGrams: 3250,
              heightCm: null,
              sex: 'female',
            },
          ]),
        },
      },
    });
  });

  it('does not ask for a column hidden by its row condition and sends it empty', () => {
    const result = submit(
      valid({ entries: [row({ rowStatus: 'inactive', firstName: 'left over' })] }),
    );
    expect('variables' in result && JSON.parse(result.variables.entries.value as string)).toEqual([
      expect.objectContaining({ rowStatus: 'inactive', firstName: '' }),
    ]);
  });

  it('refuses a missing required cell and a cell outside its type', () => {
    expect(keys(valid({ entries: [row({ firstName: '' })] }))).toEqual(['e.entryIncomplete']);
    expect(keys(valid({ entries: [row({ weightGrams: '350' })] }))).toEqual(['e.entryFormat']);
    expect(keys(valid({ entries: [row({ weightGrams: '3250.5' })] }))).toEqual(['e.entryFormat']);
    expect(keys(valid({ entries: [row({ heightCm: '50.5' })] }))).toEqual([]);
    expect(keys(valid({ entries: [row({ sex: 'x' })] }))).toEqual(['e.entryFormat']);
    expect(keys(valid({ entries: [row({ eventTime: '8:30' })] }))).toEqual(['e.entryFormat']);
    expect(keys(valid({ entries: [row({ eventDate: '2026-12-11' })] }))).toEqual(['e.entryFormat']);
  });

  it('starts new rows at the column defaults and reads numbers back as text', () => {
    const start = initialInputs(def(), {}, (k) => k);
    expect(start.entries).toEqual([
      expect.objectContaining({ rowStatus: 'active', firstName: '' }),
    ]);
    const back = initialInputs(def(), { entries: [{ weightGrams: 3100 }] }, (k) => k);
    expect(back.entries).toEqual([expect.objectContaining({ weightGrams: '3100' })]);
  });

  type Mutate = (r: Record<string, unknown>) => void;
  const column = (r: Record<string, unknown>, i: number) =>
    ((r.fields as Record<string, unknown>[])[3].table as { columns: Record<string, unknown>[] })
      .columns[i];
  it.each<[string, Mutate]>([
    ['options on a text column', (r) => (column(r, 1).options = [])],
    ['a radio column with one choice', (r) => ((column(r, 0).options as unknown[]).length = 1)],
    ['a default outside the options', (r) => (column(r, 0).default = 'x')],
    ['max on a time column', (r) => (column(r, 3).max = 'today')],
    ['a column without label or placeholder', (r) => delete column(r, 1).label],
    [
      'a column condition on itself',
      (r) => (column(r, 1).when = { column: 'firstName', empty: true }),
    ],
    ['a column condition on a field', (r) => (column(r, 1).when = { field: 'acta', in: ['true'] })],
    ['an unknown column type', (r) => (column(r, 1).type = 'html')],
    [
      'a checkbox completed as String',
      (r) => {
        ((r.actions as Record<string, unknown>[])[0].complete as Record<string, unknown>).acta = {
          field: 'acta',
          type: 'String',
        };
      },
    ],
    ['max other than today on a date', (r) => ((r.fields as Record<string, unknown>[])[0].max = 5)],
  ])('refuses %s', (_, mutate) => {
    const r = raw();
    mutate(r);
    expect(() => parseDefinition(r, 'typed')).toThrow(InvalidDefinition);
  });
});

describe('a radio that starts with no choice', () => {
  const radio = () =>
    parseDefinition(
      {
        version: 1,
        form: 'pick',
        process: 'p',
        i18n: 'pick',
        intro: { edit: 'i.e', readOnly: 'i.r' },
        fields: [
          {
            name: 'outcome',
            label: 'f.outcome',
            type: 'radio',
            default: '',
            requiredMessage: 'e.outcome',
            options: [
              { value: 'accepted', label: 'o.a' },
              { value: 'denied', label: 'o.d' },
            ],
          },
        ],
        actions: [
          {
            id: 'go',
            label: 'a.go',
            workingLabel: 'a.w',
            complete: { outcome: { field: 'outcome', type: 'String' } },
          },
        ],
      },
      'pick',
    );

  it('starts empty and asks for a choice', () => {
    const d = radio();
    expect(initialInputs(d, {}, (k) => k).outcome).toBe('');
    expect(completion(d, d.actions[0], { outcome: '' })).toEqual({
      errors: [{ field: 'outcome', key: 'e.outcome' }],
    });
    expect(completion(d, d.actions[0], { outcome: 'denied' })).toMatchObject({
      variables: { outcome: { value: 'denied' } },
    });
  });
});
