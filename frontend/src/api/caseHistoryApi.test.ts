import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('../auth/keycloak', () => ({
  keycloak: { authenticated: true },
  ensureFreshToken: vi.fn(async () => 'tok-1'),
}));

import { keysOf } from './apiError';
import { CaseHistoryError, countMyCases, getCaseHistory, listMyCases } from './caseHistoryApi';

const fetchMock = vi.fn();

function ok(payload: unknown) {
  return { ok: true, status: 200, statusText: 'OK', json: async () => payload };
}

const summary = (id: string) => ({ processInstanceId: id });

beforeEach(() => {
  fetchMock.mockReset();
  vi.stubGlobal('fetch', fetchMock);
});

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('case history client', () => {
  it('sends the Bearer token and reads the count', async () => {
    fetchMock.mockResolvedValue(ok({ count: 5 }));

    await expect(countMyCases()).resolves.toBe(5);

    const [url, init] = fetchMock.mock.calls[0] as [string, RequestInit];
    expect(url).toBe('/api/cases/count');
    expect((init.headers as Record<string, string>).Authorization).toBe('Bearer tok-1');
  });

  it('follows the pages until every own case is read', async () => {
    fetchMock
      .mockResolvedValueOnce(
        ok({ items: [summary('a'), summary('b')], total: 3, page: 0, size: 200 }),
      )
      .mockResolvedValueOnce(ok({ items: [summary('c')], total: 3, page: 1, size: 200 }));

    const cases = await listMyCases();

    expect(cases.map((c) => c.processInstanceId)).toEqual(['a', 'b', 'c']);
    expect(fetchMock.mock.calls.map((c) => c[0])).toEqual([
      '/api/cases?page=0&size=200',
      '/api/cases?page=1&size=200',
    ]);
  });

  it('encodes the case id in the history path', async () => {
    fetchMock.mockResolvedValue(ok({ processInstanceId: 'a/b' }));

    await getCaseHistory('a/b');

    expect(fetchMock.mock.calls[0][0]).toBe('/api/cases/a%2Fb/history');
  });

  it('keys a missing case by the backend code', async () => {
    fetchMock.mockResolvedValue({
      ok: false,
      status: 404,
      statusText: 'Not Found',
      text: async () => JSON.stringify({ code: 'not_found', message: 'No such case.' }),
    });

    const e = await getCaseHistory('nope').catch((x: unknown) => x);

    expect(e).toBeInstanceOf(CaseHistoryError);
    expect(keysOf(e)[0]).toBe('errors:not_found');
  });
});
