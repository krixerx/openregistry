import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

// Controllable stand-in for the Keycloak singleton: `auth.authenticated`
// drives whether request() attaches a Bearer header.
const auth = vi.hoisted(() => ({ authenticated: false, token: 'tok-123' }));

vi.mock('../auth/keycloak', () => ({
  keycloak: auth,
  ensureFreshToken: vi.fn(async () => auth.token),
}));

import i18n from '../i18n';
import { keysOf } from './apiError';
import {
  serviceNameFor,
  completeTask,
  EngineError,
  listProcessDefinitions,
  startProcess,
} from './camundaClient';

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
    await listProcessDefinitions();

    const [url, init] = lastCall();
    expect(url).toBe(
      '/engine-rest/process-definition?latestVersion=true&sortBy=name&sortOrder=asc',
    );
    expect((init?.headers as Record<string, string>).Authorization).toBeUndefined();
  });

  it('attaches a fresh Bearer token once signed in', async () => {
    auth.authenticated = true;

    await listProcessDefinitions();

    const [, init] = lastCall();
    expect((init?.headers as Record<string, string>).Authorization).toBe('Bearer tok-123');
  });

  it('forces cache no-store so post-action refetches cannot serve stale data', async () => {
    await listProcessDefinitions();

    const [, init] = lastCall();
    expect(init?.cache).toBe('no-store');
    expect((init?.headers as Record<string, string>)['Content-Type']).toBe('application/json');
  });

  it('sends the active UI language as Accept-Language on a start', async () => {
    fetchMock.mockResolvedValue(jsonResponse({ id: 'pi-1' }));
    const previous = i18n.language;
    await i18n.changeLanguage('es');
    try {
      await startProcess('vehicleRegistration');
    } finally {
      await i18n.changeLanguage(previous);
    }

    const [url, init] = lastCall();
    expect(url).toBe('/engine-rest/process-definition/key/vehicleRegistration/start');
    expect((init?.headers as Record<string, string>)['Accept-Language']).toBe('es');
  });

  it('throws with status and body text on a non-2xx answer', async () => {
    fetchMock.mockResolvedValue({
      ok: false,
      status: 403,
      statusText: 'Forbidden',
      text: async () => 'no grants for you',
    });

    await expect(listProcessDefinitions()).rejects.toThrow('CIB seven REST 403: no grants for you');
  });

  it('falls back to statusText when the error body is empty', async () => {
    fetchMock.mockResolvedValue({
      ok: false,
      status: 500,
      statusText: 'Internal Server Error',
      text: async () => '',
    });

    await expect(listProcessDefinitions()).rejects.toThrow(
      'CIB seven REST 500: Internal Server Error',
    );
  });

  it('treats the 204 from task completion as void instead of parsing JSON', async () => {
    fetchMock.mockResolvedValue({
      ok: true,
      status: 204,
      statusText: 'No Content',
      text: async () => '',
    });

    await expect(completeTask('t-1', {})).resolves.toBeUndefined();

    const [url, init] = lastCall();
    expect(url).toBe('/engine-rest/task/t-1/complete');
    expect(init?.method).toBe('POST');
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

    const e = await completeTask('t-1', {}).catch((x: unknown) => x);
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

    const e = await listProcessDefinitions().catch((x: unknown) => x);
    expect(keysOf(e)[0]).toBe('errors:http.404');
  });

  it('keys a request that got no answer as network', async () => {
    fetchMock.mockRejectedValue(new TypeError('Failed to fetch'));

    const e = await listProcessDefinitions().catch((x: unknown) => x);
    expect(e).toBeInstanceOf(EngineError);
    expect(keysOf(e)[0]).toBe('errors:network');
  });
});

const defs = [
  { id: 'permitRegistration:3:x', key: 'permitRegistration', name: 'Permit Registration' },
];

describe('serviceNameFor', () => {
  it('names a case on the latest version', () => {
    expect(serviceNameFor(defs, 'permitRegistration:3:x', 'permitRegistration')).toBe(
      'Permit Registration',
    );
  });

  it('names a case on an older version by its key, not the technical key', () => {
    expect(serviceNameFor(defs, 'permitRegistration:1:old', 'permitRegistration')).toBe(
      'Permit Registration',
    );
  });

  it('falls back to the key for an unknown service', () => {
    expect(serviceNameFor(defs, 'other:1:y', 'other')).toBe('other');
  });
});
