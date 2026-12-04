import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { engineRequest } from './client';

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
