// @vitest-environment happy-dom

import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { MemoryRouter, Route, Routes } from 'react-router';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('../auth/keycloak', () => ({ keycloak: {}, ensureFreshToken: vi.fn() }));
let listed = false;
vi.mock('../pack/catalog', async (original) => ({
  ...(await original<typeof import('../pack/catalog')>()),
  issuerOf: () => (listed ? { id: 'test-authority', tone: 'primary' as const } : null),
  categoryOf: () => (listed ? 'travel' : 'other'),
}));

import i18n from '../i18n';
import { formatDate } from '../i18n/format';
import VerifyPage from './VerifyPage';

const TOKEN = 'Zm9vYmFyYmF6cXV4MTIzNA';

const certificate = {
  status: 'valid',
  serviceKey: 'vehicleRegistration',
  number: 'EE4711',
  subject: 'Skoda Octavia, VIN TMBJC23456789012X',
  issuedOn: '2026-12-23',
  withdrawnOn: null as string | null,
  rosetteSeed: 'VR000417',
};

let root: Root;
let host: HTMLDivElement;
const fetchMock = vi.fn<typeof fetch>();

function answer(status: number, body: unknown) {
  fetchMock.mockResolvedValueOnce(new Response(JSON.stringify(body), { status }));
}

async function mount(token = TOKEN) {
  await act(async () => {
    root.render(
      <MemoryRouter initialEntries={[`/verify/${token}`]}>
        <Routes>
          <Route path="/verify/:token" element={<VerifyPage />} />
        </Routes>
      </MemoryRouter>,
    );
  });
}

const text = () => host.textContent ?? '';
const heading = () => host.querySelector('h1')?.textContent;
const rings = () => [...host.querySelectorAll('.rosette-lines path')];

beforeEach(() => {
  host = document.createElement('div');
  document.body.appendChild(host);
  root = createRoot(host);
  listed = false;
  vi.stubGlobal('fetch', fetchMock);
  vi.spyOn(console, 'warn').mockImplementation(() => {});
});

afterEach(async () => {
  await act(async () => root.unmount());
  host.remove();
  fetchMock.mockReset();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe('VerifyPage', () => {
  it('says it is checking until the register answers', async () => {
    fetchMock.mockReturnValueOnce(new Promise(() => {}));
    await mount();
    expect(text()).toBe('Checking the register…');
  });

  it('states in words that a certificate is valid and shows what to compare', async () => {
    answer(200, certificate);
    await mount();
    expect(fetchMock).toHaveBeenCalledWith(`/api/public/certificates/${TOKEN}`, {
      cache: 'no-store',
    });
    expect(heading()).toBe('This certificate is valid');
    expect(text()).toContain('EE4711');
    expect(text()).toContain('VIN TMBJC23456789012X');
    expect(text()).toContain(formatDate(new Date(2026, 11, 23)));
    expect(text()).toContain('Compare with the paper');
    expect(host.querySelector('.rosette.sealed')).not.toBeNull();
    expect(host.querySelector('.rosette svg.lucide')).toBeNull();
    expect(host.querySelector('.rosette')?.getAttribute('aria-label')).toBe(
      'Pattern printed on the certificate. Status: valid.',
    );
  });

  it('shows a withdrawn certificate unsealed, every ring pale, with the date', async () => {
    answer(200, { ...certificate, status: 'withdrawn', withdrawnOn: '2026-12-24' });
    await mount();
    expect(heading()).toBe('This certificate is no longer valid');
    expect(text()).toContain(`It was withdrawn on ${formatDate(new Date(2026, 11, 24))}.`);
    expect(host.querySelector('.rosette.sealed')).toBeNull();
    expect(rings()).toHaveLength(4);
    expect(rings().filter((r) => r.classList.contains('done'))).toEqual([]);
    expect(host.querySelector('.verify-sheet.withdrawn')).not.toBeNull();
  });

  it('names the kind and issuer from the catalog, and a general word without them', async () => {
    answer(200, certificate);
    await mount();
    expect(host.querySelector('.verify-kind')?.textContent).toBe('Certificate');
    expect(host.querySelector('.verify-authority')).toBeNull();

    listed = true;
    i18n.addResourceBundle(
      'en',
      'catalog',
      {
        certificates: { vehicleRegistration: 'Registration certificate' },
        issuers: { 'test-authority': { name: 'Test Authority', sub: 'Of tests' } },
      },
      true,
      true,
    );
    try {
      await act(async () => root.unmount());
      root = createRoot(host);
      answer(200, certificate);
      await mount();
      expect(host.querySelector('.verify-kind')?.textContent).toBe('Registration certificate');
      expect(host.querySelector('.verify-authority')?.textContent).toBe('Test AuthorityOf tests');
    } finally {
      i18n.removeResourceBundle('en', 'catalog');
    }
  });

  it('says a link with no entry is not in the register', async () => {
    answer(404, { code: 'not_found', message: 'no such certificate' });
    await mount();
    expect(heading()).toBe('Not in the register');
    expect(text()).not.toContain('no such certificate');
  });

  it.each(['abc', 'abc.', 'abc%2Fdef', 'abc;def', `${TOKEN}x`])(
    'gives the malformed link %s the same answer without asking with it',
    async (token) => {
      await mount(token);
      expect(heading()).toBe('Not in the register');
      expect(fetchMock).not.toHaveBeenCalled();
    },
  );

  it.each([404, 403, 409, 429])(
    'gives no reason that reads as an answer after a %s',
    async (status) => {
      answer(status, {});
      await mount();
      expect(host.querySelector('.form-error')?.textContent).toBe(
        'Could not check the certificate: This service is not available right now. Try again later.',
      );
    },
  );

  it.each([
    ['the register being down', 503, { code: 'registry_unavailable' }],
    ['too many requests', 429, {}],
    ['a server fault', 500, {}],
    ['a 404 that is not the register answering', 404, {}],
    ['a status it does not know', 200, { ...certificate, status: 'suspended' }],
    ['no answer at all', 0, null],
  ])('says nothing about validity after %s', async (_cause, status, body) => {
    if (status === 0) fetchMock.mockRejectedValueOnce(new TypeError('offline'));
    else answer(status, body);
    await mount();
    expect(heading()).toBe('The check is not possible right now');
    expect(text()).toContain('Could not check the certificate');
    expect(text()).not.toMatch(/is valid|no longer|not in the register|withdrawn/i);
    expect(host.querySelector('.rosette')).toBeNull();
  });

  it('tries again when asked', async () => {
    answer(503, { code: 'registry_unavailable' });
    await mount();
    answer(200, certificate);
    await act(async () => host.querySelector('button')?.click());
    expect(heading()).toBe('This certificate is valid');
  });
});

describe('verification and certificate texts', () => {
  const proofWords: Record<string, RegExp> = {
    en: /proof|proves?\b|authentic|genuine|guarantee/i,
    es: /prueba|demuestra|aut[eé]ntic|genuin|garant/i,
    ar: /إثبات|يثبت|دليل|أصلي|أصالة|ضمان/,
  };

  it.each(Object.keys(proofWords))('never calls anything proof in %s', (lang) => {
    const read = (ns: string) =>
      JSON.parse(readFileSync(resolve(__dirname, `../i18n/locales/${lang}/${ns}.json`), 'utf-8'));
    const texts = JSON.stringify([read('verify'), read('components').certificate]);
    expect(texts).not.toMatch(proofWords[lang]);
  });
});
