// @vitest-environment happy-dom

import { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { MemoryRouter, Route, Routes } from 'react-router';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('../auth/keycloak', () => ({
  keycloak: { authenticated: false, token: 't' },
  ensureFreshToken: vi.fn(async () => 't'),
}));

import i18n from './index';
import { setTaskAssignee } from '../api/camundaClient';
import { actionError } from './errorText';
import ConsentPage from '../pages/ConsentPage';

const fetchMock = vi.fn();

function answer(status: number, body: unknown) {
  return {
    ok: status < 300,
    status,
    statusText: 'x',
    text: async () => (typeof body === 'string' ? body : JSON.stringify(body)),
  };
}

const roots: Root[] = [];

async function renderConsent(purpose: string): Promise<HTMLElement> {
  const host = document.createElement('div');
  document.body.appendChild(host);
  const root = createRoot(host);
  roots.push(root);
  await act(async () => {
    root.render(
      <MemoryRouter initialEntries={[`/consent/${purpose}/tok`]}>
        <Routes>
          <Route path="/consent/:purpose/:token" element={<ConsentPage />} />
        </Routes>
      </MemoryRouter>,
    );
  });
  return host;
}

let warn: ReturnType<typeof vi.spyOn>;

beforeEach(() => {
  fetchMock.mockReset();
  vi.stubGlobal('fetch', fetchMock);
  warn = vi.spyOn(console, 'warn').mockImplementation(() => {});
});

afterEach(async () => {
  await act(async () => roots.splice(0).forEach((r) => r.unmount()));
  vi.unstubAllGlobals();
  warn.mockRestore();
  document.body.innerHTML = '';
  localStorage.clear();
  await i18n.changeLanguage('en');
  document.documentElement.lang = '';
  document.documentElement.dir = '';
});

describe('every error the portal shows is in the active language', () => {
  it('shows an expired consent link in Spanish without the server text', async () => {
    await i18n.changeLanguage('es');
    fetchMock.mockResolvedValue(
      answer(404, { code: 'unknown_token', message: 'This confirmation link is unknown.' }),
    );
    const text = (await renderConsent('plain')).textContent ?? '';
    expect(text).toContain(
      'No se pudo cargar la página de firma: Este enlace no existe o ya venció.',
    );
    expect(text).not.toContain('This confirmation link');
    expect(warn).toHaveBeenCalled();
  });

  it('prefers the pack text consent:<purpose>.errors.<code> when it exists', async () => {
    await i18n.changeLanguage('en');
    i18n.addResourceBundle(
      'en',
      'consent',
      { owner: { errors: { unknown_token: 'This owner link has expired.' } } },
      true,
      true,
    );
    fetchMock.mockResolvedValue(answer(404, { code: 'unknown_token', message: 'x' }));
    const text = (await renderConsent('owner')).textContent ?? '';
    expect(text).toContain('Could not load the signing page: This owner link has expired.');
    const other = (await renderConsent('plain')).textContent ?? '';
    expect(other).toContain('This link is unknown or has expired.');
  });

  it('shows an engine 403 VariablePolicyViolation on task completion in Spanish', async () => {
    await i18n.changeLanguage('es');
    fetchMock.mockResolvedValue(
      answer(403, { type: 'VariablePolicyViolation', message: 'Variable x is not allowed' }),
    );
    const e = await setTaskAssignee('t-1', 'bart').catch((x: unknown) => x);
    const shown = actionError(i18n.t, 'completeTask', e);
    expect(shown).toBe(
      'No se pudo completar la tarea: Algunos de los valores enviados no se permiten en este formulario.',
    );
    expect(shown).not.toContain('not allowed');
  });

  it('shows the status text for an unknown code with Arabic active, the server message only in the console', async () => {
    await i18n.changeLanguage('ar');
    fetchMock.mockResolvedValue(
      answer(409, { code: 'brand_new_code', message: 'Something English happened' }),
    );
    const e = await setTaskAssignee('t-1', 'bart').catch((x: unknown) => x);
    const shown = actionError(i18n.t, 'completeTask', e);
    expect(shown).toBe(
      `${i18n.t('errors:action.completeTask', { reason: i18n.t('errors:http.409') })}`,
    );
    expect(shown).toContain('لم يعد العنصر في هذه الحالة');
    expect(shown).not.toContain('English');
    expect(JSON.stringify(warn.mock.calls)).toContain('Something English happened');
  });

  it('shows the network text when the request got no answer', async () => {
    await i18n.changeLanguage('es');
    fetchMock.mockRejectedValue(new TypeError('Failed to fetch'));
    const e = await setTaskAssignee('t-1', 'bart').catch((x: unknown) => x);
    expect(actionError(i18n.t, 'completeTask', e)).toBe(
      'No se pudo completar la tarea: No se pudo conectar con el servidor.',
    );
  });
});
