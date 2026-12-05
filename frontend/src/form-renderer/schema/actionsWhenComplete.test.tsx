// @vitest-environment happy-dom
import { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import '../../i18n';
import SchemaForm from './SchemaForm';
import { parseDefinition } from './definition';

const definition = {
  version: 1,
  form: 'complete-first',
  process: 'p',
  i18n: 'complete-first',
  intro: { edit: 'intro.edit', readOnly: 'intro.readOnly' },
  actionsWhenComplete: true,
  fields: [
    { name: 'ownerCode', label: 'f.ownerCode', type: 'text', requiredMessage: 'e.required' },
  ],
  actions: [
    { id: 'print-declaration', label: 'a.print', kind: 'print' },
    {
      id: 'submit',
      label: 'a.submit',
      style: 'primary',
      workingLabel: 'a.working',
      complete: { ownerCode: { field: 'ownerCode', type: 'String' } },
    },
  ],
};

describe('actionsWhenComplete (COL-59)', () => {
  let container: HTMLDivElement;
  let root: Root;

  beforeEach(() => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => new Response(JSON.stringify(definition))),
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

  async function draw(data: Record<string, unknown>, def: unknown = definition) {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => new Response(JSON.stringify(def))),
    );
    await act(async () => {
      root.render(
        <SchemaForm
          definition={parseDefinition(def, 'complete-first')}
          data={data}
          onComplete={vi.fn()}
          submitting={false}
          readOnly={false}
          task={{ id: 't', name: 'n' } as never}
        />,
      );
    });
    await act(async () => {});
    return [...container.querySelectorAll('button')].map((b) => b.textContent);
  }

  it('hides print and submit while a required field is empty', async () => {
    const buttons = await draw({});
    expect(buttons).not.toContain('a.print');
    expect(buttons).not.toContain('a.submit');
    expect(container.querySelector('.form-status:not(.form-status-ready)')).not.toBeNull();
    expect(buttons).toContain('Check completeness');
  });

  it('shows them once the form would be accepted', async () => {
    const buttons = await draw({ ownerCode: '90072800217' });
    expect(buttons).toContain('a.print');
    expect(buttons).toContain('a.submit');
    expect(buttons).not.toContain('Check completeness');
    expect(container.querySelector('.form-status-ready')).not.toBeNull();
  });

  it('marks the missing field and opens its tab when completeness is checked', async () => {
    const tabbed = {
      ...definition,
      layout: {
        type: 'tabs',
        sections: [
          { id: 'first', title: 'tabs.first', fields: ['note'] },
          { id: 'second', title: 'tabs.second', fields: ['ownerCode'] },
        ],
      },
      fields: [{ name: 'note', label: 'f.note', type: 'text' }, definition.fields[0]],
    };
    await draw({}, tabbed);
    const selected = () =>
      container.querySelector('[role="tab"][aria-selected="true"]')?.textContent;
    expect(selected()).toBe('tabs.first');
    expect(container.querySelector('[aria-invalid="true"]')).toBeNull();
    const check = [...container.querySelectorAll('button')].find(
      (b) => b.textContent === 'Check completeness',
    );
    await act(async () => check!.click());
    expect(selected()).toBe('tabs.second');
    expect(container.querySelector('[aria-invalid="true"]')).not.toBeNull();
  });
});
