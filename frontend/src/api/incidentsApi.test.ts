import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

// Controllable stand-in for the Keycloak singleton: `auth.authenticated`
// drives whether request() attaches a Bearer header.
const auth = vi.hoisted(() => ({ authenticated: false, token: 'tok-123' }));

vi.mock('../auth/keycloak', () => ({
  keycloak: auth,
  ensureFreshToken: vi.fn(async () => auth.token),
}));

import { keysOf } from './apiError';
import { IncidentsApiError, listIncidents, retryIncident } from './incidentsApi';

type FetchArgs = [string, RequestInit | undefined];

const fetchMock = vi.fn();

function jsonResponse(payload: unknown, status = 200) {
  return {
    ok: status >= 200 && status < 300,
    status,
    statusText: 'OK',
    json: async () => payload,
    text: async () => JSON.stringify(payload),
  };
}

beforeEach(() => {
  auth.authenticated = false;
  fetchMock.mockReset();
  fetchMock.mockResolvedValue(jsonResponse([]));
  vi.stubGlobal('fetch', fetchMock);
});

afterEach(() => {
  vi.unstubAllGlobals();
});

function lastCall(): FetchArgs {
  return fetchMock.mock.calls[fetchMock.mock.calls.length - 1] as FetchArgs;
}

describe('incidents client', () => {
  it('lists the incidents from the backend, without a Bearer while signed out', async () => {
    await listIncidents();

    const [url, init] = lastCall();
    expect(url).toBe('/api/backoffice/incidents');
    expect(init?.cache).toBe('no-store');
    expect((init?.headers as Record<string, string>).Authorization).toBeUndefined();
  });

  it('attaches a fresh Bearer token once signed in', async () => {
    auth.authenticated = true;

    await listIncidents();

    const [, init] = lastCall();
    expect((init?.headers as Record<string, string>).Authorization).toBe('Bearer tok-123');
  });

  it('retries an incident by its own id', async () => {
    fetchMock.mockResolvedValue({ ok: true, status: 204, statusText: 'No Content' });

    await expect(retryIncident('inc/1')).resolves.toBeUndefined();

    const [url, init] = lastCall();
    expect(url).toBe('/api/backoffice/incidents/inc%2F1/retry');
    expect(init?.method).toBe('POST');
  });

  it('keys a refusal by the backend code', async () => {
    fetchMock.mockResolvedValue({
      ok: false,
      status: 409,
      statusText: 'Conflict',
      text: async () => JSON.stringify({ code: 'not_retryable', message: 'nope' }),
    });

    const e = await retryIncident('inc-2').catch((x: unknown) => x);
    expect(e).toBeInstanceOf(IncidentsApiError);
    expect(keysOf(e)[0]).toBe('errors:not_retryable');
  });

  it('keys a request that got no answer as network', async () => {
    fetchMock.mockRejectedValue(new TypeError('Failed to fetch'));

    const e = await listIncidents().catch((x: unknown) => x);
    expect(keysOf(e)[0]).toBe('errors:network');
  });
});
