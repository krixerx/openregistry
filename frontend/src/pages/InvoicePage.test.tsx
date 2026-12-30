// @vitest-environment happy-dom

import { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { MemoryRouter, Route, Routes } from 'react-router';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import '../i18n';
import { formatDate } from '../i18n/format';
import InvoicePage from './InvoicePage';

const TOKEN = 'cGF5bG9hZA.c2lnbmF0dXJl';
const API = `/api/public/invoices/${TOKEN}`;

const invoice = {
  processDefinitionKey: 'someService',
  serviceName: 'Some state fee',
  filename: 'state-fee-invoice-4711.pdf',
  createdAt: '2026-12-30T09:15:00Z',
};

let root: Root;
let host: HTMLDivElement;
const fetchMock = vi.fn<typeof fetch>();
const assign = vi.fn();

function answer(status: number, body: unknown) {
  fetchMock.mockResolvedValueOnce(new Response(JSON.stringify(body), { status }));
}

async function mount(token = TOKEN) {
  await act(async () => {
    root.render(
      <MemoryRouter initialEntries={[`/invoice/${token}`]}>
        <Routes>
          <Route path="/invoice/:token" element={<InvoicePage />} />
        </Routes>
      </MemoryRouter>,
    );
  });
}

const click = () => act(async () => host.querySelector('button')?.click());
const text = () => host.textContent ?? '';
const heading = () => host.querySelector('h1')?.textContent;

beforeEach(() => {
  host = document.createElement('div');
  document.body.appendChild(host);
  root = createRoot(host);
  vi.stubGlobal('fetch', fetchMock);
  vi.spyOn(window.location, 'assign').mockImplementation(assign);
  vi.spyOn(console, 'warn').mockImplementation(() => {});
});

afterEach(async () => {
  await act(async () => root.unmount());
  host.remove();
  fetchMock.mockReset();
  assign.mockReset();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe('InvoicePage', () => {
  it('names the fee, the file and its date, and downloads nothing by itself', async () => {
    answer(200, invoice);
    await mount();
    expect(heading()).toBe('State fee invoice');
    expect(text()).toContain('Some state fee');
    expect(text()).toContain('state-fee-invoice-4711.pdf');
    expect(text()).toContain(formatDate(invoice.createdAt));
    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(fetchMock).toHaveBeenCalledWith(API, { cache: 'no-store' });
    expect(assign).not.toHaveBeenCalled();
  });

  it('downloads the file when asked', async () => {
    answer(200, invoice);
    await mount();
    answer(200, { url: 'https://files.example/invoice', expiresIn: 60 });
    await click();
    expect(fetchMock).toHaveBeenLastCalledWith(`${API}/download`, { method: 'POST' });
    expect(assign).toHaveBeenCalledWith('https://files.example/invoice');
  });

  it('says a link the backend does not know is not valid', async () => {
    answer(404, { code: 'unknown_link', message: 'server text' });
    await mount();
    expect(heading()).toBe('This link is not valid');
    expect(text()).not.toContain('server text');
    expect(host.querySelector('button')).toBeNull();
  });

  it.each(['abc', 'a.b.c', 'a%2Fb.c'])(
    'gives the malformed link %s the same answer without asking with it',
    async (token) => {
      await mount(token);
      expect(fetchMock).not.toHaveBeenCalled();
      expect(heading()).toBe('This link is not valid');
    },
  );

  it('says so when the link expired while the page was open', async () => {
    answer(200, invoice);
    await mount();
    answer(404, { code: 'unknown_link', message: 'gone' });
    await click();
    expect(heading()).toBe('This link is not valid');
    expect(assign).not.toHaveBeenCalled();
  });

  it.each([
    [503, { code: 'unavailable' }],
    [429, {}],
    [404, {}],
  ])(
    'does not call the link invalid after a %s that says nothing about it',
    async (status, body) => {
      answer(status, body);
      await mount();
      expect(heading()).toBe('The invoice cannot be shown right now');
      expect(host.querySelector('.form-error')?.textContent).toContain(
        'Could not load the invoice',
      );

      answer(200, invoice);
      await click();
      expect(heading()).toBe('State fee invoice');
    },
  );

  it('keeps the page and names the failure when the download does not start', async () => {
    answer(200, invoice);
    await mount();
    answer(503, { code: 'unavailable' });
    await click();
    expect(host.querySelector('.form-error')?.textContent).toContain('Could not download the file');
    expect(heading()).toBe('State fee invoice');
    expect(host.querySelector('button')?.disabled).toBe(false);
  });
});
