// @vitest-environment happy-dom
import { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import '../../i18n';
import SchemaForm from './SchemaForm';
import { InvalidDefinition, parseDefinition } from './definition';

function raw(hints?: unknown): Record<string, unknown> {
  return {
    version: 1,
    form: 'hints',
    process: 'demo',
    i18n: 'demo',
    intro: { edit: 'i.edit', readOnly: 'i.ro' },
    summary: [],
    notices: [],
    ...(hints !== undefined ? { hints } : {}),
    fields: [
      { name: 'name', label: 'f.name', hint: 'h.name' },
      { name: 'count', label: 'f.count', type: 'number', hint: 'h.count' },
      {
        name: 'kind',
        label: 'f.kind',
        type: 'radio',
        hint: 'h.kind',
        options: [
          { value: 'a', label: 'o.a' },
          { value: 'b', label: 'o.b' },
        ],
      },
    ],
    actions: [
      {
        id: 'submit',
        label: 'a.submit',
        style: 'primary',
        workingLabel: 'a.working',
        complete: { name: { field: 'name', type: 'String' } },
      },
    ],
  };
}

describe('hints below', () => {
  it('parses hints: below and refuses another value', () => {
    expect(parseDefinition(raw('below'), 'hints').hints).toBe('below');
    expect(parseDefinition(raw(), 'hints').hints).toBeUndefined();
    expect(() => parseDefinition(raw('above'), 'hints')).toThrow(InvalidDefinition);
  });

  let container: HTMLDivElement;
  let root: Root;
  beforeEach(() => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    container = document.createElement('div');
    document.body.appendChild(container);
    root = createRoot(container);
  });
  afterEach(() => {
    act(() => root.unmount());
    container.remove();
    vi.unstubAllGlobals();
  });

  async function draw(def: Record<string, unknown>) {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => new Response(JSON.stringify(def), { status: 200 })),
    );
    await act(async () => {
      root.render(
        <SchemaForm
          definition={parseDefinition(def, 'hints')}
          data={{}}
          onComplete={vi.fn()}
          submitting={false}
          task={{ id: 't', name: 'n' } as never}
        />,
      );
    });
    await act(async () => {});
  }

  it('draws every hint after its control, in the small hint style', async () => {
    await draw(raw('below'));
    const hints = [...container.querySelectorAll('.field-hint-below')];
    expect(hints.map((h) => h.textContent)).toEqual(['h.name', 'h.count', 'h.kind']);
    for (const h of hints) {
      const control = h.parentElement!.querySelector('input')!;
      expect(control.compareDocumentPosition(h) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    }
  });

  it('keeps hints under the label without the key', async () => {
    await draw(raw());
    expect(container.querySelectorAll('.field-hint-below')).toHaveLength(0);
    const hint = container.querySelector('.field-hint')!;
    const input = hint.parentElement!.querySelector('input')!;
    expect(hint.compareDocumentPosition(input) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  });
});

describe('notice tones and style', () => {
  const withNotice = (extra: Record<string, unknown>, tone: string) => ({
    ...raw(),
    ...extra,
    notices: [{ text: 'n.x', tone }],
  });
  it('takes the tones danger and success and the text style', () => {
    const d = parseDefinition(withNotice({ noticeStyle: 'text' }, 'danger'), 'hints');
    expect(d.noticeStyle).toBe('text');
    expect(d.notices[0].tone).toBe('danger');
    expect(parseDefinition(withNotice({}, 'success'), 'hints').notices[0].tone).toBe('success');
    expect(() => parseDefinition(withNotice({}, 'error'), 'hints')).toThrow(InvalidDefinition);
    expect(() => parseDefinition(withNotice({ noticeStyle: 'box' }, 'info'), 'hints')).toThrow(
      InvalidDefinition,
    );
  });
});
