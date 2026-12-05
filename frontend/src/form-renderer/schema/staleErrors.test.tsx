// @vitest-environment happy-dom
import { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import '../../i18n';
import SchemaForm from './SchemaForm';
import { parseDefinition } from './definition';

const definition = {
  version: 1,
  form: 'stale',
  process: 'p',
  i18n: 'stale',
  intro: { edit: 'intro.edit', readOnly: 'intro.readOnly' },
  actionsWhenComplete: true,
  fields: [
    {
      name: 'declarant',
      label: 'f.declarant',
      type: 'radio',
      default: 'director',
      options: [
        { value: 'parents', label: 'o.parents' },
        { value: 'director', label: 'o.director' },
      ],
    },
    {
      name: 'directorName',
      label: 'f.directorName',
      type: 'text',
      requiredMessage: 'e.directorName',
      when: { field: 'declarant', in: ['director'] },
    },
  ],
  actions: [
    {
      id: 'submit',
      label: 'a.submit',
      style: 'primary',
      workingLabel: 'a.working',
      complete: {
        declarant: { field: 'declarant', type: 'String' },
        directorName: { field: 'directorName', type: 'String' },
      },
    },
  ],
};

describe('errors shown after a check', () => {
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

  it('drops an error once another choice makes it void', async () => {
    await act(async () => {
      root.render(
        <SchemaForm
          definition={parseDefinition(definition, 'stale')}
          data={{}}
          onComplete={vi.fn()}
          submitting={false}
          readOnly={false}
          task={{ id: 't', name: 'n' } as never}
        />,
      );
    });
    await act(async () => {});
    const check = [...container.querySelectorAll('button')].find(
      (b) => b.textContent === 'Check completeness',
    );
    await act(async () => check!.click());
    expect(container.textContent).toContain('e.directorName');
    const parents = container.querySelector('input[type="radio"][value="parents"]') as HTMLElement;
    await act(async () => parents.click());
    expect(container.textContent).not.toContain('e.directorName');
  });
});
