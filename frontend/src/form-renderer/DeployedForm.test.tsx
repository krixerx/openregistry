// @vitest-environment happy-dom
import { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import i18n from '../i18n';
import { leafKeys, packForm, packFormTexts } from '../pack/packForms';
import { ApiError } from '../api/apiError';
import DeployedForm from './DeployedForm';

function text(bundle: unknown, key: string): unknown {
  return key.split('.').reduce<unknown>((o, k) => (o as Record<string, unknown>)?.[k], bundle);
}

describe('a deployed Camunda form', () => {
  let container: HTMLDivElement;
  let root: Root;

  beforeEach(() => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    vi.spyOn(console, 'warn').mockImplementation(() => {});
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => new Response('[]', { status: 200 })),
    );
    container = document.createElement('div');
    document.body.appendChild(container);
    root = createRoot(container);
  });

  afterEach(async () => {
    act(() => root.unmount());
    container.remove();
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
    await i18n.changeLanguage('en');
  });

  async function draw(load: () => Promise<unknown>, formId?: string) {
    await act(async () => {
      root.render(
        <DeployedForm
          load={load}
          formId={formId}
          data={{}}
          onComplete={vi.fn()}
          submitting={false}
          task={{ id: 't', name: 'n' } as never}
        />,
      );
    });
    await act(async () => {});
  }

  it('draws in Spanish from its own texts with no English left', async () => {
    await i18n.changeLanguage('es');
    const load = () => Promise.resolve(packForm('owner-vehicle'));
    await draw(load, 'owner-vehicle');

    const { en, es } = packFormTexts('owner-vehicle');
    const shown = container.textContent ?? '';
    expect(shown).toContain(text(es, 'fields.firstName.label'));
    const english = leafKeys(en)
      .map((key) => [text(en, key), text(es, key)])
      .filter(([e, s]) => typeof e === 'string' && e !== s && e.length > 3 && !e.includes('{{'));
    expect(english.length).toBeGreaterThan(0);
    for (const [e] of english) {
      const escaped = (e as string).replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
      expect(shown).not.toMatch(new RegExp(`(?<!\\p{L})${escaped}(?!\\p{L})`, 'u'));
    }
  });

  it('says no form was found when the server has none', async () => {
    const notFound = new ApiError({ httpStatus: 404, serverMessage: 'x' });
    await draw(() => Promise.reject(notFound), 'owner-vehicle');
    expect(container.querySelector('.form-error')?.textContent).toBe('No form definition found.');
  });

  it('says the form could not be loaded when the server fails', async () => {
    const outage = new ApiError({ httpStatus: 500, serverMessage: 'x' });
    await draw(() => Promise.reject(outage), 'owner-vehicle');
    const shown = container.querySelector('.form-error')?.textContent ?? '';
    expect(shown).toMatch(/^Could not load the form: /);
    expect(shown).not.toContain('No form definition found');
  });

  it('keeps a read-only form on screen while it reads it again', async () => {
    const view = (load: () => Promise<unknown>, reloadKey: string) =>
      act(async () => {
        root.render(
          <DeployedForm
            load={load}
            reloadKey={reloadKey}
            data={{}}
            onComplete={vi.fn()}
            submitting={false}
            readOnly
            task={{ id: 't', name: 'n' } as never}
          />,
        );
      });
    const load = () => Promise.resolve(packForm('owner-vehicle'));
    await view(load, 'a');
    await act(async () => {});
    const shown = container.textContent;

    await view(() => new Promise(() => {}), 'b');
    expect(container.textContent).toBe(shown);
  });

  it('refuses a form that is not the one the task names', async () => {
    await draw(() => Promise.resolve(packForm('owner-vehicle')), 'vehicle-review');
    expect(container.querySelector('.form-error')?.textContent).toBe(
      'The form definition for vehicle-review is invalid.',
    );
  });
});
