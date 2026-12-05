// @vitest-environment happy-dom
import { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import '../../i18n';
import SchemaForm from './SchemaForm';
import { parseDefinition } from './definition';
import { setDateFormat } from '../../i18n/dateFormat';

const def = {
  version: 1,
  form: 'dated',
  process: 'demo',
  i18n: 'demo',
  intro: { edit: 'i.edit', readOnly: 'i.ro' },
  summary: [{ label: 's.when', variable: 'seen' }],
  notices: [],
  fields: [{ name: 'day', label: 'f.day', type: 'date', requiredMessage: 'e.day' }],
  actions: [
    {
      id: 'submit',
      label: 'a.submit',
      style: 'primary',
      workingLabel: 'a.working',
      complete: { day: { field: 'day', type: 'String' } },
    },
  ],
};

describe('dates in the pack format on screen', () => {
  let container: HTMLDivElement;
  let root: Root;
  beforeEach(() => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => new Response(JSON.stringify(def), { status: 200 })),
    );
    container = document.createElement('div');
    document.body.appendChild(container);
    root = createRoot(container);
  });
  afterEach(() => {
    act(() => root.unmount());
    container.remove();
    vi.unstubAllGlobals();
    setDateFormat(null);
  });

  async function draw(onComplete = vi.fn()) {
    await act(async () => {
      root.render(
        <SchemaForm
          definition={parseDefinition(def, 'dated')}
          data={{ day: '2026-01-07', seen: '2026-02-03' }}
          onComplete={onComplete}
          submitting={false}
          task={{ id: 't', name: 'n' } as never}
        />,
      );
    });
    await act(async () => {});
    return onComplete;
  }

  it('shows and takes dd/mm/yyyy and still sends ISO', async () => {
    setDateFormat('dd/mm/yyyy');
    const onComplete = await draw();
    const input = container.querySelector<HTMLInputElement>('input')!;
    expect(input.type).toBe('text');
    expect(input.value).toBe('07/01/2026');
    expect(container.querySelector('.summary dd')!.textContent).toBe('03/02/2026');
    act(() => {
      const setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!;
      setter.call(input, '09/01/2026');
      input.dispatchEvent(new Event('input', { bubbles: true }));
    });
    act(() => container.querySelector<HTMLButtonElement>('.btn-primary')!.click());
    expect(onComplete).toHaveBeenCalledWith({ day: { value: '2026-01-09', type: 'String' } });
  });

  it('keeps the native date input without a pack format', async () => {
    await draw();
    expect(container.querySelector<HTMLInputElement>('input')!.type).toBe('date');
    expect(container.querySelector('.summary dd')!.textContent).toBe('2026-02-03');
  });
});
