import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

// Controllable stand-in for the Keycloak singleton: `auth.authenticated`
// drives whether request() attaches a Bearer header.
const auth = vi.hoisted(() => ({ authenticated: false, token: 'tok-123' }));

vi.mock('../auth/keycloak', () => ({
  keycloak: auth,
  ensureFreshToken: vi.fn(async () => auth.token),
}));

import { keysOf } from './apiError';
import { EngineError, listIncidents, setJobRetries } from './camundaClient';

type FetchArgs = [string, RequestInit | undefined];

const fetchMock = vi.fn();

function jsonResponse(payload: unknown, status = 200) {
  return {
    ok: status >= 200 && status < 300,
    status,
    statusText: 'OK',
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

describe('request plumbing', () => {
  it('omits the Authorization header while signed out', async () => {
    await listIncidents();

    const [url, init] = lastCall();
    expect(url).toBe('/engine-rest/incident?sortBy=incidentTimestamp&sortOrder=desc');
    expect((init?.headers as Record<string, string>).Authorization).toBeUndefined();
  });

  it('attaches a fresh Bearer token once signed in', async () => {
    auth.authenticated = true;

    await listIncidents();

    const [, init] = lastCall();
    expect((init?.headers as Record<string, string>).Authorization).toBe('Bearer tok-123');
  });

  it('forces cache no-store so post-action refetches cannot serve stale data', async () => {
    await listIncidents();

    const [, init] = lastCall();
    expect(init?.cache).toBe('no-store');
    expect((init?.headers as Record<string, string>)['Content-Type']).toBe('application/json');
  });

  it('throws with status and body text on a non-2xx answer', async () => {
    fetchMock.mockResolvedValue({
      ok: false,
      status: 403,
      statusText: 'Forbidden',
      text: async () => 'no grants for you',
    });

    await expect(listIncidents()).rejects.toThrow('CIB seven REST 403: no grants for you');
  });

  it('falls back to statusText when the error body is empty', async () => {
    fetchMock.mockResolvedValue({
      ok: false,
      status: 500,
      statusText: 'Internal Server Error',
      text: async () => '',
    });

    await expect(listIncidents()).rejects.toThrow('CIB seven REST 500: Internal Server Error');
  });

  it('treats the 204 from a retries change as void instead of parsing JSON', async () => {
    fetchMock.mockResolvedValue({
      ok: true,
      status: 204,
      statusText: 'No Content',
      text: async () => '',
    });

    await expect(setJobRetries('j-1', 3)).resolves.toBeUndefined();

    const [url, init] = lastCall();
    expect(url).toBe('/engine-rest/job/j-1/retries');
    expect(init?.method).toBe('PUT');
  });
});

describe('engine errors', () => {
  it('keys a refusal by the engine error type', async () => {
    fetchMock.mockResolvedValue({
      ok: false,
      status: 403,
      statusText: 'Forbidden',
      text: async () => JSON.stringify({ type: 'VariablePolicyViolation', message: 'nope' }),
    });

    const e = await setJobRetries('j-1', 3).catch((x: unknown) => x);
    expect(e).toBeInstanceOf(EngineError);
    expect(keysOf(e)[0]).toBe('errors:engine.VariablePolicyViolation');
    expect((e as EngineError).httpStatus).toBe(403);
  });

  it('keys an answer without a type by its status', async () => {
    fetchMock.mockResolvedValue({
      ok: false,
      status: 404,
      statusText: 'Not Found',
      text: async () => '',
    });

    const e = await listIncidents().catch((x: unknown) => x);
    expect(keysOf(e)[0]).toBe('errors:http.404');
  });

  it('keys a request that got no answer as network', async () => {
    fetchMock.mockRejectedValue(new TypeError('Failed to fetch'));

    const e = await listIncidents().catch((x: unknown) => x);
    expect(e).toBeInstanceOf(EngineError);
    expect(keysOf(e)[0]).toBe('errors:network');
  });
});
