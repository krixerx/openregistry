// @vitest-environment happy-dom

import { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { MemoryRouter } from 'react-router';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('../auth/keycloak', () => ({
  keycloak: { authenticated: false },
  ensureFreshToken: vi.fn(async () => 't'),
}));

import '../i18n';
import PersonsPage from './PersonsPage';

const PERSON = {
  id: 'p-1',
  personalCode: '39001010001',
  givenName: 'Bart',
  familyName: 'Simpson',
  contacts: [
    { kind: 'email', value: 'bart@example.org', relation: 'self', name: null, primary: true },
  ],
};

const fetchMock = vi.fn();

function answer(status: number, body: unknown) {
  return {
    ok: status < 300,
    status,
    statusText: 'x',
    text: async () => JSON.stringify(body),
    json: async () => body,
  };
}

let root: Root;
let host: HTMLDivElement;

async function render(path = '/persons') {
  await act(async () => {
    root.render(
      <MemoryRouter initialEntries={[path]}>
        <PersonsPage />
      </MemoryRouter>,
    );
  });
}

async function type(input: HTMLInputElement, value: string) {
  await act(async () => {
    const setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!;
    setter.call(input, value);
    input.dispatchEvent(new Event('input', { bubbles: true }));
  });
}

async function click(el: Element) {
  await act(async () => {
    (el as HTMLElement).click();
  });
}

const button = (label: RegExp) =>
  [...host.querySelectorAll('button')].find((b) => label.test(b.textContent ?? ''))!;
const inputs = () => [...host.querySelectorAll('input')] as HTMLInputElement[];

async function searchFor(code: string) {
  await type(inputs()[0], code);
  await click(button(/^Search$/));
}

beforeEach(() => {
  (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
  vi.stubGlobal('fetch', fetchMock);
  vi.spyOn(console, 'warn').mockImplementation(() => {});
  host = document.createElement('div');
  document.body.appendChild(host);
  root = createRoot(host);
});

afterEach(() => {
  act(() => root.unmount());
  host.remove();
  fetchMock.mockReset();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe('PersonsPage', () => {
  it('shows the person found by personal code', async () => {
    fetchMock.mockResolvedValueOnce(answer(200, PERSON));
    await render();
    await searchFor('39001010001');
    expect(fetchMock.mock.calls[0][0]).toBe('/api/backoffice/persons/search');
    expect(JSON.parse(fetchMock.mock.calls[0][1].body)).toEqual({ personalCode: '39001010001' });
    expect(inputs().map((i) => i.value)).toContain('Bart');
    expect(inputs().map((i) => i.value)).toContain('bart@example.org');
  });

  it('offers to add a person when the code is unknown, and creates them', async () => {
    fetchMock
      .mockResolvedValueOnce(answer(404, { code: 'person_not_found', message: 'x' }))
      .mockResolvedValueOnce(answer(201, PERSON));
    await render();
    await searchFor('39001010001');
    expect(host.textContent).toContain('No person with code 39001010001');

    const [, given, family] = inputs();
    await type(given, 'Bart');
    await type(family, 'Simpson');
    await click(button(/^Add person$/));

    const [url, init] = fetchMock.mock.calls[1];
    expect(url).toBe('/api/backoffice/persons');
    expect(JSON.parse(init.body)).toEqual({
      personalCode: '39001010001',
      givenName: 'Bart',
      familyName: 'Simpson',
      contacts: [],
    });
    expect(host.textContent).toContain('Saved.');
  });

  it('shows a duplicate as text', async () => {
    fetchMock
      .mockResolvedValueOnce(answer(404, { code: 'person_not_found', message: 'x' }))
      .mockResolvedValueOnce(answer(409, { code: 'person_exists', message: 'x' }));
    await render();
    await searchFor('39001010001');
    await click(button(/^Add person$/));
    expect(host.querySelector('.form-error')?.textContent).toContain(
      'A person with this personal code already exists.',
    );
  });

  it('sends a second primary email and shows the refusal as text', async () => {
    fetchMock
      .mockResolvedValueOnce(answer(200, PERSON))
      .mockResolvedValueOnce(answer(400, { code: 'two_primary_contacts', message: 'x' }));
    await render();
    await searchFor('39001010001');
    await click(button(/^Add contact$/));
    const selects = [...host.querySelectorAll('select')] as HTMLSelectElement[];
    await act(async () => {
      selects[selects.length - 2].value = 'email';
      selects[selects.length - 2].dispatchEvent(new Event('change', { bubbles: true }));
    });
    const all = inputs();
    await type(
      all.find((i) => i.value === '' && i.type === 'text')!,
      'second@example.org',
    );
    await click(inputs().filter((i) => i.type === 'checkbox')[1]);
    await click(button(/^Save$/));
    expect(fetchMock.mock.calls[1][0]).toBe('/api/backoffice/persons/p-1');
    expect(fetchMock.mock.calls[1][1].method).toBe('PUT');
    const sent = JSON.parse(fetchMock.mock.calls[1][1].body).contacts;
    expect(
      sent.filter((c: { kind: string; primary: boolean }) => c.kind === 'email' && c.primary),
    ).toHaveLength(2);
    expect(host.querySelector('.form-error')?.textContent).toContain(
      'Only one contact of each type can be the primary one.',
    );
  });

  it('shows an unavailable registry on search as text', async () => {
    fetchMock.mockResolvedValueOnce(
      answer(503, { code: 'person_registry_unavailable', message: 'x' }),
    );
    await render();
    await searchFor('39001010001');
    expect(host.querySelector('.form-error')?.textContent).toContain(
      'The person registry is not available. Try again later.',
    );
  });

  it('shows a refused change as text', async () => {
    fetchMock
      .mockResolvedValueOnce(answer(200, PERSON))
      .mockResolvedValueOnce(answer(501, { code: 'not_supported', message: 'x' }));
    await render();
    await searchFor('39001010001');
    await click(button(/^Save$/));
    expect(host.querySelector('.form-error')?.textContent).toContain(
      'This registry does not accept changes.',
    );
  });

  it('searches on arrival when the link carries a code', async () => {
    fetchMock.mockResolvedValueOnce(answer(200, PERSON));
    await render('/persons?code=39001010001');
    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(inputs().map((i) => i.value)).toContain('Simpson');
  });
});
