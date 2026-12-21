import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

const auth = vi.hoisted(() => ({ authenticated: true }));

vi.mock('../auth/keycloak', () => ({
  keycloak: auth,
  ensureFreshToken: vi.fn(async () => 'tok-1'),
}));

import i18n from '../i18n';
import { keysOf } from './apiError';
import {
  FormsError,
  getCaseFormValues,
  getTaskFormValues,
  saveTaskDraft,
  startCase,
  submitTask,
} from './formsApi';

const fetchMock = vi.fn();

function answer(status: number, body?: unknown) {
  return {
    ok: status >= 200 && status < 300,
    status,
    statusText: 'x',
    text: async () => (body === undefined ? '' : JSON.stringify(body)),
    json: async () => body,
  };
}

function lastCall(): [string, RequestInit] {
  return fetchMock.mock.calls[fetchMock.mock.calls.length - 1] as [string, RequestInit];
}

beforeEach(() => {
  auth.authenticated = true;
  fetchMock.mockReset();
  vi.stubGlobal('fetch', fetchMock);
  vi.spyOn(console, 'warn').mockImplementation(() => {});
});

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe('formsApi', () => {
  it('reads the task values with the Bearer and no cache', async () => {
    fetchMock.mockResolvedValue(answer(200, { values: { a: 1 }, draft: true }));
    expect(await getTaskFormValues('t/1')).toEqual({ values: { a: 1 }, draft: true });
    const [url, init] = lastCall();
    expect(url).toBe('/api/forms/tasks/t%2F1');
    expect((init.headers as Record<string, string>).Authorization).toBe('Bearer tok-1');
    expect(init.cache).toBe('no-store');
  });

  it('saves a draft with PUT and the typed variables', async () => {
    fetchMock.mockResolvedValue(answer(204));
    await saveTaskDraft('t-1', { note: { value: 'x', type: 'String' } });
    const [url, init] = lastCall();
    expect(url).toBe('/api/forms/tasks/t-1/draft');
    expect(init.method).toBe('PUT');
    expect(JSON.parse(String(init.body))).toEqual({
      variables: { note: { value: 'x', type: 'String' } },
    });
  });

  it('sends nothing for an empty draft', async () => {
    await saveTaskDraft('t-1', {});
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('submits with POST and treats already_submitted as success', async () => {
    fetchMock.mockResolvedValue(answer(200, { status: 'already_submitted' }));
    await expect(submitTask('t-1', {})).resolves.toBeUndefined();
    const [url, init] = lastCall();
    expect(url).toBe('/api/forms/tasks/t-1');
    expect(init.method).toBe('POST');
  });

  it('keys a refusal by the backend code', async () => {
    fetchMock.mockResolvedValue(answer(409, { code: 'submission_pending', message: 'm' }));
    const e = await submitTask('t-1', {}).catch((x: unknown) => x);
    expect(e).toBeInstanceOf(FormsError);
    expect(keysOf(e)[0]).toBe('errors:submission_pending');
  });

  it('starts a case with an empty body and the UI language', async () => {
    fetchMock.mockResolvedValue(answer(200, { id: 'pi-1' }));
    const previous = i18n.language;
    await i18n.changeLanguage('es');
    try {
      expect(await startCase('businessRegistration')).toEqual({ id: 'pi-1' });
    } finally {
      await i18n.changeLanguage(previous);
    }
    const [url, init] = lastCall();
    expect(url).toBe('/api/forms/processes/businessRegistration/start');
    expect(init.body).toBe('{}');
    expect((init.headers as Record<string, string>)['Accept-Language']).toBe('es');
  });

  it('starts with typed start variables when given', async () => {
    fetchMock.mockResolvedValue(answer(200, { id: 'pi-2' }));
    await startCase('exampleService', { amount: { value: 30, type: 'Integer' } });
    expect(JSON.parse(String(lastCall()[1].body))).toEqual({
      variables: { amount: { value: 30, type: 'Integer' } },
    });
  });

  it('reads the values of a case for a form', async () => {
    fetchMock.mockResolvedValue(answer(200, { values: { company: 'Acme' } }));
    expect(await getCaseFormValues('c1', 'business-details')).toEqual({ company: 'Acme' });
    expect(lastCall()[0]).toBe('/api/forms/cases/c1?form=business-details');
  });

  it('keys a request that got no answer as network', async () => {
    fetchMock.mockRejectedValue(new TypeError('Failed'));
    const e = await getTaskFormValues('t-1').catch((x: unknown) => x);
    expect(keysOf(e)[0]).toBe('errors:network');
  });
});
