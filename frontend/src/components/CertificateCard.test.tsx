// @vitest-environment happy-dom

import { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('../auth/keycloak', () => ({
  keycloak: { authenticated: true },
  ensureFreshToken: () => Promise.resolve('staff-token'),
}));

import '../i18n';
import CertificateCard from './CertificateCard';

const valid = {
  number: 'EE4711',
  subject: 'Skoda Octavia, VIN TMBJC23456789012X',
  issuedOn: '2026-12-23',
  status: 'valid',
  withdrawnAt: null,
  withdrawnBy: null,
  withdrawnReason: null,
};

const withdrawn = {
  ...valid,
  status: 'withdrawn',
  withdrawnAt: '2026-12-24T10:00:00Z',
  withdrawnBy: 'homer',
  withdrawnReason: 'Issued with a wrong VIN',
};

let root: Root;
let host: HTMLDivElement;
const fetchMock = vi.fn<typeof fetch>();

function answer(status: number, body: unknown) {
  fetchMock.mockResolvedValueOnce(new Response(JSON.stringify(body), { status }));
}

async function mount() {
  await act(async () => root.render(<CertificateCard processInstanceId="p1" />));
}

const text = () => host.textContent ?? '';

function button(name: string): HTMLButtonElement | undefined {
  return [...host.querySelectorAll('button')].find((b) => b.textContent === name);
}

async function click(name: string) {
  const found = button(name);
  if (!found) throw new Error(`no button '${name}'`);
  await act(async () => found.click());
}

async function typeReason(value: string) {
  const area = host.querySelector('textarea')!;
  const setter = Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, 'value')!.set!;
  await act(async () => {
    setter.call(area, value);
    area.dispatchEvent(new Event('input', { bubbles: true }));
  });
}

async function reachConfirmation(reason: string) {
  await click('Withdraw certificate');
  await typeReason(reason);
  await click('Continue');
}

beforeEach(() => {
  host = document.createElement('div');
  document.body.appendChild(host);
  root = createRoot(host);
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

describe('CertificateCard', () => {
  it('withdraws a valid certificate only after it is confirmed as final', async () => {
    answer(200, valid);
    await mount();
    expect(text()).toContain('EE4711');
    await reachConfirmation('  Issued with a wrong VIN  ');
    expect(text()).toContain('This is final.');
    expect(fetchMock).toHaveBeenCalledTimes(1);

    answer(200, withdrawn);
    await click('Withdraw certificate');
    const [url, init] = fetchMock.mock.calls[1];
    expect(url).toBe('/api/backoffice/cases/p1/certificate/withdrawal');
    expect(init?.method).toBe('POST');
    expect(init?.body).toBe('{"reason":"Issued with a wrong VIN"}');
    expect(init?.headers).toMatchObject({ Authorization: 'Bearer staff-token' });
    expect(text()).toContain('homer');
    expect(button('Withdraw certificate')).toBeUndefined();
  });

  it('asks for a reason of at most 500 characters before going on', async () => {
    answer(200, valid);
    await mount();
    await click('Withdraw certificate');
    expect(button('Continue')?.disabled).toBe(true);
    await typeReason('   ');
    expect(button('Continue')?.disabled).toBe(true);
    expect(host.querySelector('textarea')?.maxLength).toBe(500);
  });

  it('shows the recorded withdrawal and offers none', async () => {
    answer(200, withdrawn);
    await mount();
    expect(text()).toContain('Withdrawn');
    expect(text()).toContain('Issued with a wrong VIN');
    expect(text()).toContain('homer');
    expect(host.querySelector('button')).toBeNull();
  });

  it('draws nothing for a case with no certificate', async () => {
    answer(404, { code: 'not_found' });
    await mount();
    expect(host.innerHTML).toBe('');
  });

  it('says so when the certificate cannot be loaded', async () => {
    answer(503, { code: 'registry_unavailable' });
    await mount();
    expect(text()).toContain(
      'Could not load the certificate: The registry is not available. Try again later.',
    );
    expect(host.querySelector('button')).toBeNull();
  });

  it('keeps the certificate valid and says why a withdrawal was refused', async () => {
    answer(200, valid);
    await mount();
    await reachConfirmation('Mistake');
    answer(403, { code: 'own_case', message: 'server words' });
    await click('Withdraw certificate');
    expect(text()).toContain(
      'Could not withdraw the certificate: You applied for this case yourself',
    );
    expect(text()).not.toContain('server words');
    expect(host.querySelector('.pill-ok')).not.toBeNull();
  });

  it('shows the first withdrawal when someone else was quicker', async () => {
    answer(200, valid);
    await mount();
    await reachConfirmation('Mistake');
    answer(409, { code: 'already_withdrawn' });
    answer(200, withdrawn);
    await click('Withdraw certificate');
    expect(text()).toContain('The certificate has already been withdrawn.');
    expect(text()).toContain('Issued with a wrong VIN');
    expect(button('Withdraw certificate')).toBeUndefined();
  });
});
