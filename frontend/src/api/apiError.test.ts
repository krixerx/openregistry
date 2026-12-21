import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiError, call, errorKeys, keysOf } from './apiError';
import { ConsentError } from './consentApi';
import { DocumentsApiError } from './documentsApi';
import { PaymentError } from './paymentsApi';
import { StatisticsApiError } from './statisticsApi';
import { DraftCaseError } from './draftCaseApi';
import { PaymentLinkError } from './paymentLinkApi';
import { ServicesApiError } from './servicesApi';
import { IncidentsApiError } from './incidentsApi';
import { TasksApiError } from './tasksApi';

vi.mock('../auth/keycloak', () => ({
  keycloak: { authenticated: false },
  ensureFreshToken: vi.fn(),
}));

const fetchMock = vi.fn();

beforeEach(() => {
  vi.spyOn(console, 'warn').mockImplementation(() => undefined);
  fetchMock.mockReset();
  vi.stubGlobal('fetch', fetchMock);
});

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

function answer(status: number, body: string) {
  return {
    ok: false,
    status,
    statusText: 'Status text',
    text: async () => body,
  };
}

const clients = [
  ['consent', ConsentError],
  ['documents', DocumentsApiError],
  ['payments', PaymentError],
  ['statistics', StatisticsApiError],
  ['drafts', DraftCaseError],
  ['payment link', PaymentLinkError],
  ['services', ServicesApiError],
  ['incidents', IncidentsApiError],
  ['tasks', TasksApiError],
] as const;

describe.each(clients)('%s errors', (_, Cls) => {
  it('prefers the backend code', async () => {
    fetchMock.mockResolvedValue(
      answer(409, JSON.stringify({ code: 'already_rejected', message: 'English text' })),
    );
    const e = await call(Cls, '/x').catch((x: unknown) => x);
    expect(e).toBeInstanceOf(Cls);
    expect(keysOf(e)[0]).toBe('errors:already_rejected');
    expect((e as ApiError).serverMessage).toBe('English text');
  });

  it('then the engine type', async () => {
    fetchMock.mockResolvedValue(
      answer(403, JSON.stringify({ type: 'AuthorizationException', message: 'm' })),
    );
    const e = await call(Cls, '/x').catch((x: unknown) => x);
    expect(keysOf(e)[0]).toBe('errors:engine.AuthorizationException');
  });

  it('then the status', async () => {
    fetchMock.mockResolvedValue(answer(403, 'plain text'));
    const e = await call(Cls, '/x').catch((x: unknown) => x);
    expect(keysOf(e)[0]).toBe('errors:http.403');
  });

  it('then network', async () => {
    fetchMock.mockRejectedValue(new TypeError('Failed to fetch'));
    const e = await call(Cls, '/x').catch((x: unknown) => x);
    expect(keysOf(e)[0]).toBe('errors:network');
    expect((e as ApiError).httpStatus).toBe(0);
  });

  it('logs the server message, status and code to the console', async () => {
    fetchMock.mockResolvedValue(
      answer(404, JSON.stringify({ code: 'unknown_link', message: 'gone' })),
    );
    await call(Cls, '/x').catch(() => undefined);
    expect(console.warn).toHaveBeenCalledWith('API error', {
      status: 404,
      code: 'unknown_link',
      type: null,
      message: 'gone',
    });
  });
});

describe('errorKeys', () => {
  const base = { backendCode: null, engineType: null };

  it.each([
    [400, 'errors:http.400'],
    [401, 'errors:http.401'],
    [404, 'errors:http.404'],
    [409, 'errors:http.409'],
    [500, 'errors:http.5xx'],
    [503, 'errors:http.5xx'],
    [418, 'errors:http.4xx'],
  ])('maps status %s', (httpStatus, key) => {
    expect(errorKeys({ ...base, httpStatus })).toEqual([key]);
  });

  it('treats anything that is not an ApiError as network', () => {
    expect(keysOf(new Error('x'))).toEqual(['errors:network']);
  });

  it('lists the code, the engine type, then the status text to fall back to', () => {
    expect(errorKeys({ httpStatus: 409, backendCode: 'new_code', engineType: null })).toEqual([
      'errors:new_code',
      'errors:http.409',
    ]);
    expect(errorKeys({ httpStatus: 0, backendCode: null, engineType: null })).toEqual([
      'errors:network',
    ]);
  });
});
