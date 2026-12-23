// @vitest-environment happy-dom

import { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { MemoryRouter, Route, Routes } from 'react-router';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import '../i18n';

const api = vi.hoisted(() => ({ getStatus: vi.fn(), approve: vi.fn() }));
vi.mock('../api/consentApi', async (original) => ({
  ...(await original<typeof import('../api/consentApi')>()),
  ...api,
}));

import { ConsentError } from '../api/consentApi';
import ConsentPage from './ConsentPage';

const pending = {
  state: 'pending',
  details: {},
  documents: {},
  applicantName: 'Bart Simpson',
  current: { partyId: 'p1', name: 'Lisa Simpson', status: 'pending', isApplicant: false },
  parties: [{ partyId: 'p1', name: 'Lisa Simpson', status: 'pending', isApplicant: false }],
};

describe('ConsentPage', () => {
  let host: HTMLDivElement;
  let root: Root;

  beforeEach(async () => {
    vi.useFakeTimers();
    vi.stubGlobal('IS_REACT_ACT_ENVIRONMENT', true);
    api.getStatus.mockReset().mockResolvedValue(pending);
    api.approve.mockReset();
    host = document.createElement('div');
    document.body.appendChild(host);
    root = createRoot(host);
    await act(async () =>
      root.render(
        <MemoryRouter initialEntries={['/consent/founder/token']}>
          <Routes>
            <Route path="/consent/:purpose/:token" element={<ConsentPage />} />
          </Routes>
        </MemoryRouter>,
      ),
    );
  });

  afterEach(async () => {
    await act(async () => root.unmount());
    host.remove();
    vi.unstubAllGlobals();
    vi.useRealTimers();
  });

  it('keeps the error of a refused signature through the polls that follow', async () => {
    api.approve.mockRejectedValue(
      new ConsentError({ httpStatus: 409, backendCode: 'not_waiting', serverMessage: 'refused' }),
    );
    await act(async () => (host.querySelector('.btn-primary') as HTMLButtonElement).click());
    expect(host.querySelector('.form-error')).not.toBeNull();

    const polls = api.getStatus.mock.calls.length;
    await act(async () => {
      await vi.advanceTimersByTimeAsync(6500);
    });
    expect(api.getStatus.mock.calls.length).toBeGreaterThan(polls);
    expect(host.querySelector('.form-error')).not.toBeNull();
  });

  it('does not take a longer rejection reason than the backend does', async () => {
    await act(async () => (host.querySelector('.btn-danger') as HTMLButtonElement).click());
    expect(host.querySelector('textarea')?.maxLength).toBe(1000);
  });
});
