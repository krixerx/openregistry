// @vitest-environment happy-dom
import { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import '../../i18n';
import { InvalidDefinition, parseDefinition } from './definition';
import SchemaForm from './SchemaForm';

const definition = {
  version: 1,
  form: 'pick',
  process: 'p',
  i18n: 'pick',
  intro: { edit: 'intro.edit', readOnly: 'intro.readOnly' },
  fields: [
    {
      name: 'office',
      label: 'f.office',
      type: 'select',
      source: { registry: 'offices', value: 'name', label: 'o.name', error: 'e.load' },
    },
    {
      name: 'director',
      label: 'f.director',
      type: 'select',
      source: {
        registry: 'directors',
        value: 'name',
        label: 'o.name',
        error: 'e.load',
        pickSingle: true,
        parent: { field: 'office', property: 'office' },
      },
    },
  ],
  actions: [
    {
      id: 'submit',
      label: 'a.submit',
      style: 'primary',
      workingLabel: 'a.working',
      complete: { director: { field: 'director', type: 'String' } },
    },
  ],
};

const registries: Record<string, unknown[]> = {
  offices: [{ name: 'H1' }, { name: 'H2' }],
  directors: [
    { name: 'Dra. Ana Pérez', office: 'H1' },
    { name: 'Dr. Luis Gómez', office: 'H2' },
    { name: 'Dr. Raúl Soto', office: 'H2' },
  ],
};

describe('select with pickSingle', () => {
  let container: HTMLDivElement;
  let root: Root;

  beforeEach(() => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    vi.stubGlobal(
      'fetch',
      vi.fn(async (url: string) => {
        const name = String(url).split('/').pop() ?? '';
        return new Response(JSON.stringify(registries[name] ?? definition));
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

  it('picks the only entry of the parent, and none when there are several', async () => {
    await act(async () => {
      root.render(
        <SchemaForm
          definition={parseDefinition(definition, 'pick')}
          data={{ office: 'H1' }}
          onComplete={vi.fn()}
          submitting={false}
          readOnly={false}
          task={{ id: 't', name: 'n' } as never}
        />,
      );
    });
    await act(async () => {});
    const selects = container.querySelectorAll('select');
    expect((selects[1] as HTMLSelectElement).value).toBe('Dra. Ana Pérez');

    act(() => root.unmount());
    root = createRoot(container);
    await act(async () => {
      root.render(
        <SchemaForm
          definition={parseDefinition(definition, 'pick')}
          data={{ office: 'H2' }}
          onComplete={vi.fn()}
          submitting={false}
          readOnly={false}
          task={{ id: 't2', name: 'n' } as never}
        />,
      );
    });
    await act(async () => {});
    expect((container.querySelectorAll('select')[1] as HTMLSelectElement).value).toBe('');
  });

  it('drops a stored name while no parent is chosen', async () => {
    await act(async () => {
      root.render(
        <SchemaForm
          definition={parseDefinition(definition, 'pick')}
          data={{ director: 'Bart Simpson' }}
          onComplete={vi.fn()}
          submitting={false}
          readOnly={false}
          task={{ id: 't3', name: 'n' } as never}
        />,
      );
    });
    await act(async () => {});
    const select = container.querySelectorAll('select')[1] as HTMLSelectElement;
    expect(select.value).toBe('');
    expect([...select.options].map((o) => o.value)).not.toContain('Bart Simpson');
  });
});

describe('pickSingle in the definition', () => {
  it('refuses any value but true', () => {
    const withPick = (pickSingle: unknown) => ({
      ...definition,
      fields: definition.fields.map((f) =>
        f.name === 'director' ? { ...f, source: { ...f.source, pickSingle } } : f,
      ),
    });
    expect(() => parseDefinition(withPick(true), 'pick')).not.toThrow();
    expect(() => parseDefinition(withPick(false), 'pick')).toThrow(InvalidDefinition);
    expect(() => parseDefinition(withPick('yes'), 'pick')).toThrow(InvalidDefinition);
  });
});
