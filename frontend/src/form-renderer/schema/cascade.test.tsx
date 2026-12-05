// @vitest-environment happy-dom
import { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import '../../i18n';
import SchemaForm from './SchemaForm';
import { InvalidDefinition, parseDefinition } from './definition';
import { childEntries } from './fields';
import { applyChange, completion } from './values';

/** Three cascading selects: region > town > clinic. */
function raw(): Record<string, unknown> {
  const select = (name: string, registry: string, parent?: Record<string, unknown>) => ({
    name,
    label: `f.${name}`,
    type: 'select',
    placeholder: `f.${name}.ph`,
    requiredMessage: `e.${name}`,
    source: {
      registry,
      value: 'name',
      label: 'f.option',
      error: 'e.load',
      ...(parent ? { parent } : {}),
    },
  });
  return {
    version: 1,
    form: 'cascade',
    process: 'demo',
    i18n: 'demo',
    intro: { edit: 'i.edit', readOnly: 'i.ro' },
    summary: [],
    notices: [],
    fields: [
      select('region', 'regions'),
      select('town', 'towns', { field: 'region', property: 'regionKey', match: 'key' }),
      select('clinic', 'clinics', { field: 'town', property: 'town' }),
    ],
    actions: [
      {
        id: 'submit',
        label: 'a.submit',
        style: 'primary',
        workingLabel: 'a.working',
        complete: {
          region: { field: 'region', type: 'String' },
          town: { field: 'town', type: 'String' },
          clinic: { field: 'clinic', type: 'String' },
        },
      },
    ],
  };
}

const REGISTRIES: Record<string, Record<string, unknown>[]> = {
  regions: [
    { key: 'N', name: 'North' },
    { key: 'S', name: 'South' },
  ],
  towns: [
    { name: 'Alder', regionKey: 'N' },
    { name: 'Birch', regionKey: 'N' },
    { name: 'Cedar', regionKey: 'S' },
  ],
  clinics: [
    { key: 'one@Alder', name: 'Clinic One', town: 'Alder' },
    { key: 'one@Birch', name: 'Clinic One', town: 'Birch' },
    { key: 'two@Cedar', name: 'Clinic Two', town: 'Cedar' },
  ],
};

describe('a cascading select definition', () => {
  it('takes the parent registry and, by default, the parent value as match', () => {
    const d = parseDefinition(raw(), 'cascade');
    expect(d.fields[1].source!.parent).toEqual({
      field: 'region',
      property: 'regionKey',
      match: 'key',
      registry: 'regions',
      parentValue: 'name',
    });
    expect(d.fields[2].source!.parent!.match).toBe('name');
  });

  it.each([
    ['a parent that comes later', (f: Record<string, unknown>[]) => f.reverse()],
    [
      'a parent that is no select',
      (f: Record<string, unknown>[]) =>
        ((f[1].source as Record<string, unknown>).parent = { field: 'nope', property: 'x' }),
    ],
    [
      'an unknown parent key',
      (f: Record<string, unknown>[]) =>
        (((f[1].source as Record<string, unknown>).parent as Record<string, unknown>).script = 'x'),
    ],
    [
      'a parent without property',
      (f: Record<string, unknown>[]) =>
        delete ((f[1].source as Record<string, unknown>).parent as Record<string, unknown>)
          .property,
    ],
  ])('refuses %s', (_, mutate) => {
    const r = raw();
    mutate(r.fields as Record<string, unknown>[]);
    expect(() => parseDefinition(r, 'cascade')).toThrow(InvalidDefinition);
  });
});

describe('cascading values', () => {
  const d = parseDefinition(raw(), 'cascade');
  const parent = (i: number) => d.fields[i].source!.parent!;

  it('offers only the entries of the parent choice, none without one', () => {
    const towns = childEntries(REGISTRIES.towns, REGISTRIES.regions, parent(1), 'North');
    expect(towns.map((e) => e.name)).toEqual(['Alder', 'Birch']);
    expect(childEntries(REGISTRIES.towns, REGISTRIES.regions, parent(1), '')).toEqual([]);
    expect(childEntries(REGISTRIES.towns, REGISTRIES.regions, parent(1), 'West')).toEqual([]);
    const clinics = childEntries(REGISTRIES.clinics, REGISTRIES.towns, parent(2), 'Birch');
    expect(clinics.map((e) => e.name)).toEqual(['Clinic One']);
  });

  it('clears the children, and theirs, when a parent choice changes', () => {
    const start = { region: 'North', town: 'Alder', clinic: 'Clinic One' };
    expect(applyChange(d, start, 'region', 'South')).toEqual({
      region: 'South',
      town: '',
      clinic: '',
    });
    expect(applyChange(d, start, 'town', 'Birch')).toEqual({
      region: 'North',
      town: 'Birch',
      clinic: '',
    });
    expect(applyChange(d, start, 'region', 'North')).toEqual(start);
    expect(applyChange(d, start, 'clinic', '')).toEqual({ ...start, clinic: '' });
  });

  it('still requires every level on submit', () => {
    const result = completion(d, d.actions[0], { region: 'North', town: '', clinic: '' });
    expect('errors' in result && result.errors.map((e) => e.field)).toEqual(['town', 'clinic']);
  });
});

describe('cascading selects on screen', () => {
  let container: HTMLDivElement;
  let root: Root;

  beforeEach(() => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    vi.stubGlobal(
      'fetch',
      vi.fn(async (url: string) => {
        const name = url.split('/').pop()!;
        const body = name === 'cascade.json' ? raw() : REGISTRIES[name];
        return new Response(JSON.stringify(body), { status: 200 });
      }),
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

  const selects = () => [...container.querySelectorAll<HTMLSelectElement>('select')];
  const options = (s: HTMLSelectElement) =>
    [...s.options].map((o) => o.value).filter((v) => v !== '');
  const choose = (s: HTMLSelectElement, value: string) =>
    act(() => {
      s.value = value;
      s.dispatchEvent(new Event('change', { bubbles: true }));
    });

  it('filters each level by the one above and clears it on a new choice', async () => {
    await act(async () => {
      root.render(
        <SchemaForm
          definition={parseDefinition(raw(), 'cascade')}
          data={{}}
          onComplete={vi.fn()}
          submitting={false}
          task={{ id: 't', name: 'n' } as never}
        />,
      );
    });
    await act(async () => {});
    await act(async () => {});
    const [region, town, clinic] = selects();
    expect(options(region)).toEqual(['North', 'South']);
    expect(options(town)).toEqual([]);
    expect(town.disabled).toBe(true);
    choose(region, 'North');
    expect(options(selects()[1])).toEqual(['Alder', 'Birch']);
    choose(selects()[1], 'Birch');
    expect(options(selects()[2])).toEqual(['Clinic One']);
    choose(selects()[2], 'Clinic One');
    choose(selects()[0], 'South');
    expect(selects()[1].value).toBe('');
    expect(selects()[2].value).toBe('');
    expect(options(selects()[1])).toEqual(['Cedar']);
    expect(clinic.disabled).toBe(true);
  });
});
