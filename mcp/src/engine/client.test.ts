import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { businessRequest, engineRequest } from './client';

describe('engineRequest Accept-Language', () => {
  const fetchMock = vi.fn();

  beforeEach(() => {
    fetchMock.mockResolvedValue(new Response('{"id":"pi-1"}', { status: 200 }));
    vi.stubGlobal('fetch', fetchMock);
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    fetchMock.mockReset();
  });

  function sentHeaders(): Record<string, string> {
    return (fetchMock.mock.calls[0][1] as RequestInit).headers as Record<string, string>;
  }

  it('sends the given language as Accept-Language', async () => {
    const result = await engineRequest('/engine-rest/process-definition/key/x/start', {
      bearer: 'Bearer t',
      method: 'POST',
      body: { variables: {} },
      acceptLanguage: 'es',
    });

    expect(result.ok).toBe(true);
    expect(sentHeaders()['Accept-Language']).toBe('es');
  });

  it('sets no Accept-Language without a language', async () => {
    const result = await engineRequest('/engine-rest/process-definition/key/x/start', {
      bearer: 'Bearer t',
      method: 'POST',
      body: { variables: {} },
    });

    expect(result.ok).toBe(true);
    expect(Object.keys(sentHeaders())).toEqual(['Authorization', 'Accept', 'Content-Type']);
  });
});

describe('businessRequest refusals', () => {
  const fetchMock = vi.fn();

  beforeEach(() => vi.stubGlobal('fetch', fetchMock));

  afterEach(() => {
    vi.unstubAllGlobals();
    fetchMock.mockReset();
  });

  it("keeps the backend's code and message on a 403", async () => {
    fetchMock.mockResolvedValue(
      new Response('{"code":"not_writable","message":"Field \'x\' is not on this form."}', {
        status: 403,
      }),
    );
    const result = await businessRequest('/api/forms/tasks/t-1', {
      bearer: 'Bearer t',
      method: 'POST',
      body: { variables: {} },
    });

    expect(result).toMatchObject({ ok: false, status: 403, code: 'not_writable' });
    expect((fetchMock.mock.calls[0][1] as RequestInit).headers).toMatchObject({
      Authorization: 'Bearer t',
    });
  });

  it('keeps a retryable registry outage distinct from an engine error', async () => {
    fetchMock.mockResolvedValue(
      new Response('{"code":"registry_unavailable","message":"try again"}', { status: 503 }),
    );
    const result = await businessRequest('/api/forms/tasks/t-1', { bearer: 'Bearer t' });

    expect(result).toMatchObject({ ok: false, code: 'registry_unavailable', retryable: true });
  });

  it('falls back to the generic code when a 403 body is not a refusal', async () => {
    fetchMock.mockResolvedValue(new Response('denied', { status: 403 }));
    const result = await businessRequest('/api/forms/tasks/t-1', { bearer: 'Bearer t' });

    expect(result).toMatchObject({ ok: false, status: 403, code: 'forbidden' });
  });

  it('sends nothing without a Bearer', async () => {
    const result = await businessRequest('/api/forms/tasks/t-1', { bearer: '' });

    expect(result).toMatchObject({ ok: false, status: 401, code: 'no_bearer' });
    expect(fetchMock).not.toHaveBeenCalled();
  });
});
