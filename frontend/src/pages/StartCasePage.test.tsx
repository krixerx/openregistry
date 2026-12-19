// @vitest-environment happy-dom

import { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('../auth/keycloak', () => ({
  keycloak: { authenticated: false },
  ensureFreshToken: vi.fn(async () => 't'),
}));

import '../i18n';
import StartCasePage from './StartCasePage';

const COMPLETE = {
  id: 'p-1',
  personalCode: '39001010001',
  givenName: 'Bart',
  familyName: 'Simpson',
  contacts: [
    { kind: 'email', value: 'bart@example.org', relation: 'self', name: null, primary: true },
    { kind: 'mobile', value: '+37255500000', relation: 'self', name: null, primary: true },
  ],
};
const NO_EMAIL = { ...COMPLETE, contacts: [COMPLETE.contacts[1]] };

const fetchMock = vi.fn();
const routes: Record<string, () => unknown> = {};

function answer(status: number, body: unknown) {
  return {
    ok: status < 300,
    status,
    statusText: 'x',
    text: async () => JSON.stringify(body),
    json: async () => body,
  };
}

function WorklistProbe() {
  return <p>worklist {useLocation().search.replace('?case=', '')}</p>;
}

let root: Root;
let host: HTMLDivElement;

async function type(el: HTMLInputElement, value: string) {
  await act(async () => {
    const setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!;
    setter.call(el, value);
    el.dispatchEvent(new Event('input', { bubbles: true }));
  });
}

async function click(el: Element) {
  await act(async () => {
    (el as HTMLElement).click();
  });
}

const button = (label: RegExp) =>
  [...host.querySelectorAll('button')].find((b) => label.test(b.textContent ?? ''))!;

async function pickAndFind(person: unknown) {
  routes['POST /api/backoffice/persons/search'] = () => answer(200, person);
  await act(async () => {
    root.render(
      <MemoryRouter initialEntries={['/start']}>
        <Routes>
          <Route path="/start" element={<StartCasePage />} />
          <Route path="/tasks/:id" element={<p>task page</p>} />
          <Route path="/" element={<WorklistProbe />} />
        </Routes>
      </MemoryRouter>,
    );
  });
  const select = host.querySelector('select') as HTMLSelectElement;
  await act(async () => {
    select.value = 'vehicleRegistration';
    select.dispatchEvent(new Event('change', { bubbles: true }));
  });
  await type(host.querySelector('input') as HTMLInputElement, '39001010001');
  await click(button(/^Find person$/));
}

beforeEach(() => {
  (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
  fetchMock.mockImplementation(async (url: string, init?: RequestInit) => {
    const handler = routes[`${init?.method ?? 'GET'} ${url.split('?')[0]}`];
    if (!handler) throw new Error(`unexpected ${init?.method ?? 'GET'} ${url}`);
    return handler();
  });
  routes['GET /api/public/services'] = () =>
    answer(200, [
      { id: 'd1', key: 'vehicleRegistration', name: 'Vehicle registration', version: 1 },
    ]);
  vi.stubGlobal('fetch', fetchMock);
  vi.spyOn(console, 'warn').mockImplementation(() => {});
  host = document.createElement('div');
  document.body.appendChild(host);
  root = createRoot(host);
});

afterEach(() => {
  act(() => root.unmount());
  host.remove();
  for (const k of Object.keys(routes)) delete routes[k];
  fetchMock.mockReset();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe('StartCasePage', () => {
  it('links to the persons page when the primary email is missing, and blocks the start', async () => {
    await pickAndFind(NO_EMAIL);
    expect(host.querySelector('.form-error')?.textContent).toContain('no primary email');
    const link = host.querySelector('a') as HTMLAnchorElement;
    expect(link.getAttribute('href')).toBe('/persons?code=39001010001');
    expect((button(/^Start case$/) as HTMLButtonElement).disabled).toBe(true);
  });

  it('shows the backend refusal for missing contacts', async () => {
    routes['POST /api/backoffice/cases'] = () =>
      answer(400, { code: 'missing_contacts', message: 'x', missing: ['email'] });
    await pickAndFind(COMPLETE);
    await click(button(/^Start case$/));
    expect(host.querySelector('.form-error')?.textContent).toContain(
      'The person needs a primary email and a primary phone number.',
    );
    expect(host.querySelector('a')?.getAttribute('href')).toBe('/persons?code=39001010001');
  });

  it('starts the case and opens its first task', async () => {
    routes['POST /api/backoffice/cases'] = () =>
      answer(201, { processInstanceId: 'pi-9', owner: 'person:p-1' });
    routes['GET /engine-rest/task'] = () => answer(200, [{ id: 'task-7' }]);
    await pickAndFind(COMPLETE);
    await click(button(/^Start case$/));
    const start = fetchMock.mock.calls.find((c) => c[0] === '/api/backoffice/cases')!;
    expect(JSON.parse(start[1].body)).toEqual({
      serviceKey: 'vehicleRegistration',
      personalCode: '39001010001',
    });
    expect(host.textContent).toContain('task page');
  });

  it('opens the worklist on the case, with one start only, when the task lookup fails', async () => {
    routes['POST /api/backoffice/cases'] = () =>
      answer(201, { processInstanceId: 'pi 9', owner: 'person:p-1' });
    routes['GET /engine-rest/task'] = () => answer(500, { message: 'x' });
    await pickAndFind(COMPLETE);
    await click(button(/^Start case$/));
    expect(host.textContent).toContain('worklist pi%209');
    expect(host.textContent).not.toContain('Could not start the case');
    expect(fetchMock.mock.calls.filter((c) => c[0] === '/api/backoffice/cases')).toHaveLength(1);
  });

  it('retries an empty task lookup until the task appears', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    routes['POST /api/backoffice/cases'] = () =>
      answer(201, { processInstanceId: 'pi-9', owner: 'person:p-1' });
    let calls = 0;
    routes['GET /engine-rest/task'] = () => answer(200, ++calls < 2 ? [] : [{ id: 'task-7' }]);
    await pickAndFind(COMPLETE);
    await click(button(/^Start case$/));
    await act(async () => {
      await vi.advanceTimersByTimeAsync(600);
    });
    vi.useRealTimers();
    expect(calls).toBe(2);
    expect(host.textContent).toContain('task page');
  });
});
