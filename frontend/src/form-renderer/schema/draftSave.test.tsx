// @vitest-environment happy-dom
import { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import '../../i18n';
import SchemaForm from './SchemaForm';
import { draftVariables } from './values';
import { parseDefinition } from './definition';

const definition = {
  version: 1,
  form: 'draft',
  process: 'p',
  i18n: 'draft',
  intro: { edit: 'intro.edit', readOnly: 'intro.readOnly' },
  fields: [
    { name: 'note', label: 'f.note', type: 'text' },
    { name: 'count', label: 'f.count', type: 'number' },
  ],
  actions: [
    {
      id: 'submit',
      label: 'a.submit',
      style: 'primary',
      workingLabel: 'a.working',
      complete: {
        note: { field: 'note', type: 'String' },
        count: { field: 'count', type: 'Integer' },
      },
    },
  ],
};

describe('task draft', () => {
  let container: HTMLDivElement;
  let root: Root;
  const calls: { url: string; body: string }[] = [];

  beforeEach(() => {
    vi.useFakeTimers();
    calls.length = 0;
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    vi.stubGlobal(
      'fetch',
      vi.fn(async (url: string, init?: RequestInit) => {
        if (init?.method === 'PUT') {
          calls.push({ url: String(url), body: String(init.body) });
          return new Response(null, { status: 204 });
        }
        return new Response(JSON.stringify(definition));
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
    vi.useRealTimers();
  });

  it('is saved shortly after a change, not before and not without one', async () => {
    await act(async () => {
      root.render(
        <SchemaForm
          definition={parseDefinition(definition, 'draft')}
          data={{}}
          onComplete={vi.fn()}
          submitting={false}
          readOnly={false}
          task={{ id: 'task-1', name: 'n' } as never}
        />,
      );
    });
    await act(async () => {
      await vi.advanceTimersByTimeAsync(5000);
    });
    expect(calls).toHaveLength(0);

    const input = container.querySelector('input[type="text"]') as HTMLInputElement;
    await act(async () => {
      const set = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!;
      set.call(input, 'Dra. Ana');
      input.dispatchEvent(new Event('input', { bubbles: true }));
    });
    await act(async () => {
      await vi.advanceTimersByTimeAsync(1000);
    });
    expect(calls).toHaveLength(0);
    await act(async () => {
      await vi.advanceTimersByTimeAsync(1000);
    });
    expect(calls).toHaveLength(1);
    expect(calls[0].url).toContain('/api/forms/tasks/task-1/draft');
    expect(JSON.parse(calls[0].body).variables.note).toEqual({
      value: 'Dra. Ana',
      type: 'String',
    });
  });

  it('writes an emptied field as empty and skips what is not an input of the action', () => {
    const def = parseDefinition(definition, 'draft');
    const vars = draftVariables(def, { note: '', count: '3' });
    expect(vars.note).toEqual({ value: '', type: 'String' });
    expect(vars.count).toEqual({ value: 3, type: 'Integer' });
  });

  it('is saved at once when the form is left before the delay is over', async () => {
    await act(async () => {
      root.render(
        <SchemaForm
          definition={parseDefinition(definition, 'draft')}
          data={{}}
          onComplete={vi.fn()}
          submitting={false}
          readOnly={false}
          task={{ id: 'task-2', name: 'n' } as never}
        />,
      );
    });
    await act(async () => {});
    const input = container.querySelector('input[type="text"]') as HTMLInputElement;
    await act(async () => {
      const set = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!;
      set.call(input, 'Left early');
      input.dispatchEvent(new Event('input', { bubbles: true }));
    });
    expect(calls).toHaveLength(0);
    await act(async () => root.unmount());
    await act(async () => {});
    expect(calls).toHaveLength(1);
    expect(calls[0].url).toContain('/api/forms/tasks/task-2/draft');
    root = createRoot(container);
  });

  it('is saved again after a refused submit', async () => {
    await act(async () => {
      root.render(
        <SchemaForm
          definition={parseDefinition(definition, 'draft')}
          data={{}}
          onComplete={vi.fn(async () => false)}
          submitting={false}
          readOnly={false}
          task={{ id: 'task-4', name: 'n' } as never}
        />,
      );
    });
    await act(async () => {});
    const submit = Array.from(container.querySelectorAll('button')).find(
      (b) => b.textContent === 'a.submit',
    )!;
    await act(async () => submit.click());
    const input = container.querySelector('input[type="text"]') as HTMLInputElement;
    await act(async () => {
      const set = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!;
      set.call(input, 'Corrected');
      input.dispatchEvent(new Event('input', { bubbles: true }));
    });
    await act(async () => {
      await vi.advanceTimersByTimeAsync(2000);
    });
    expect(calls).toHaveLength(1);
    expect(JSON.parse(calls[0].body).variables.note.value).toBe('Corrected');
  });

  it('is not saved once the form is completed', async () => {
    const onComplete = vi.fn(async () => {});
    await act(async () => {
      root.render(
        <SchemaForm
          definition={parseDefinition(definition, 'draft')}
          data={{}}
          onComplete={onComplete}
          submitting={false}
          readOnly={false}
          task={{ id: 'task-3', name: 'n' } as never}
        />,
      );
    });
    await act(async () => {});
    const input = container.querySelector('input[type="text"]') as HTMLInputElement;
    await act(async () => {
      const set = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!;
      set.call(input, 'Done quickly');
      input.dispatchEvent(new Event('input', { bubbles: true }));
    });
    const submit = Array.from(container.querySelectorAll('button')).find(
      (b) => b.textContent === 'a.submit',
    )!;
    await act(async () => submit.click());
    expect(onComplete).toHaveBeenCalledOnce();
    await act(async () => {
      await vi.advanceTimersByTimeAsync(5000);
    });
    await act(async () => root.unmount());
    expect(calls).toHaveLength(0);
    root = createRoot(container);
  });
});
