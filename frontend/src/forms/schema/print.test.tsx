// @vitest-environment happy-dom
import { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import '../../i18n';
import { InvalidDefinition, parseDefinition } from './definition';
import SchemaForm from './SchemaForm';

function raw(): Record<string, unknown> {
  return {
    version: 1,
    form: 'printable',
    process: 'p',
    i18n: 'printable',
    intro: { edit: 'intro.edit', readOnly: 'intro.readOnly' },
    fields: [{ name: 'ownerCode', label: 'f.ownerCode', type: 'text' }],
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
}

describe('the print action', () => {
  it.each<[string, (r: Record<string, unknown>) => void]>([
    [
      'a print action that completes',
      (r) => {
        (r.actions as Record<string, unknown>[])[0].complete = {};
      },
    ],
    [
      'another kind',
      (r) => {
        (r.actions as Record<string, unknown>[])[0].kind = 'lookup';
      },
    ],
    [
      'only print actions',
      (r) => {
        (r.actions as unknown[]).pop();
      },
    ],
    [
      'a field revealed by a print action',
      (r) => {
        (r.fields as Record<string, unknown>[])[0].revealedBy = 'print-declaration';
      },
    ],
  ])('refuses %s', (_, mutate) => {
    const r = raw();
    mutate(r);
    expect(() => parseDefinition(r, 'printable')).toThrow(InvalidDefinition);
  });

  describe('on screen', () => {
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
      vi.restoreAllMocks();
    });

    async function draw(readOnly: boolean, onComplete = vi.fn()) {
      await act(async () => {
        root.render(
          <SchemaForm
            definition={parseDefinition(raw(), 'printable')}
            data={{ ownerCode: '90072800217' }}
            onComplete={onComplete}
            submitting={false}
            readOnly={readOnly}
            task={{ id: 't', name: 'n' } as never}
          />,
        );
      });
      await act(async () => {});
      return onComplete;
    }

    const buttons = () => [...container.querySelectorAll('button')].map((b) => b.textContent);

    it('prints only this form and completes nothing', async () => {
      const print = vi.fn(() => {
        expect(document.body.classList.contains('printing-form')).toBe(true);
        expect(container.querySelector('.form.print-target')).not.toBeNull();
      });
      vi.stubGlobal('print', print);
      const onComplete = await draw(false);
      const button = [...container.querySelectorAll('button')].find(
        (b) => b.textContent === 'a.print',
      )!;
      act(() => button.click());
      expect(print).toHaveBeenCalledOnce();
      expect(onComplete).not.toHaveBeenCalled();
      act(() => {
        window.dispatchEvent(new Event('afterprint'));
      });
      expect(document.body.classList.contains('printing-form')).toBe(false);
    });

    it('keeps the print action on a finished task and hides the others', async () => {
      await draw(true);
      expect(buttons()).toEqual(['a.print']);
    });
  });
});
