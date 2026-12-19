import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { collectRecentValues, getCaseHistory, MAX_VALUE_LENGTH } from './history';

const BEARER = 'Bearer user-token';

function summary(id: string, serviceKey: string) {
  return {
    processInstanceId: id,
    caseNumber: null,
    serviceKey,
    processDefinitionId: `${serviceKey}:1:x`,
    startedBy: 'bart',
    status: 'completed',
    outcome: null,
    startedAt: '2026-12-01T10:00:00Z',
    endedAt: '2026-12-02T10:00:00Z',
  };
}

/** Answers only the backend; any engine call fails, as if its history tables were empty. */
function backendOnly(histories: Record<string, Record<string, unknown>>, newestFirst: string[]) {
  return vi.fn(async (input: string) => {
    const url = new URL(input);
    if (url.host !== 'backend:8085') throw new Error(`unexpected call to ${input}`);
    if (url.pathname === '/api/cases') {
      const items = newestFirst.map((id) => summary(id, 'serviceA'));
      return Response.json({ items, total: items.length, page: 0, size: 20 });
    }
    const id = decodeURIComponent(url.pathname.split('/')[3]);
    if (!(id in histories)) {
      return Response.json({ code: 'not_found', message: 'No such case.' }, { status: 404 });
    }
    return Response.json({ ...summary(id, 'serviceA'), data: histories[id], steps: [] });
  });
}

describe('case history reads', () => {
  let fetchMock: ReturnType<typeof backendOnly>;

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  describe('with only the backend answering', () => {
    beforeEach(() => {
      fetchMock = backendOnly(
        {
          'pi-new': {
            phone: '555',
            vin: 'NEW',
            initiator: 'bart',
            pendingLink: 'x',
            onBehalfOf: 'bart',
            assistedBy: 'homer',
            applicantCode: '39001010001',
          },
          'pi-old': {
            phone: '111',
            civilId: '39001010000',
            approved: true,
            fee: 25,
            address: { street: 'Main' },
            notes: 'a'.repeat(MAX_VALUE_LENGTH + 1),
            empty: null,
          },
        },
        ['pi-new', 'pi-gone', 'pi-old'],
      );
      vi.stubGlobal('fetch', fetchMock);
    });

    it('builds the profile from the newest value of each scalar, skipping system names', async () => {
      const result = await collectRecentValues(BEARER);

      expect(result.ok).toBe(true);
      if (!result.ok) return;
      expect(result.total).toBe(3);
      expect(result.casesRead).toBe(2);
      expect(result.values).toEqual({
        phone: {
          value: '555',
          type: 'String',
          sourceProcessInstanceId: 'pi-new',
          sourceService: 'serviceA',
        },
        vin: {
          value: 'NEW',
          type: 'String',
          sourceProcessInstanceId: 'pi-new',
          sourceService: 'serviceA',
        },
        civilId: {
          value: '39001010000',
          type: 'String',
          sourceProcessInstanceId: 'pi-old',
          sourceService: 'serviceA',
        },
        approved: {
          value: true,
          type: 'Boolean',
          sourceProcessInstanceId: 'pi-old',
          sourceService: 'serviceA',
        },
        fee: {
          value: 25,
          type: 'Number',
          sourceProcessInstanceId: 'pi-old',
          sourceService: 'serviceA',
        },
      });
    });

    it('sends the caller Bearer on every backend call and never calls the engine', async () => {
      await collectRecentValues(BEARER);

      const urls = fetchMock.mock.calls.map(([url]) => url);
      expect(urls).toEqual([
        'http://backend:8085/api/cases?page=0&size=20',
        'http://backend:8085/api/cases/pi-new/history',
        'http://backend:8085/api/cases/pi-gone/history',
        'http://backend:8085/api/cases/pi-old/history',
      ]);
      for (const call of fetchMock.mock.calls) {
        const init = (call as unknown as [string, RequestInit])[1];
        expect((init.headers as Record<string, string>).Authorization).toBe(BEARER);
      }
    });

    it('finds one variable in the newest case holding it and stops reading', async () => {
      const result = await collectRecentValues(BEARER, 'phone');

      expect(result.ok && result.values.phone?.value).toBe('555');
      expect(fetchMock).toHaveBeenCalledTimes(2);
    });

    it('finds no inherited object member as a variable', async () => {
      const result = await collectRecentValues(BEARER, 'constructor');

      expect(result.ok && result.values.constructor).toBeUndefined();
    });

    it('answers a single case it may not see as absent', async () => {
      const result = await getCaseHistory(BEARER, 'pi-gone');

      expect(result).toEqual({ ok: true, history: null });
    });
  });

  it('returns the backend failure as the error envelope', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => new Response('', { status: 503 })),
    );

    const result = await collectRecentValues(BEARER);

    expect(result).toMatchObject({ ok: false, status: 503, retryable: true });
  });
});

describe('mcp sources', () => {
  it('read no engine history', () => {
    const offenders: string[] = [];
    const walk = (dir: string) => {
      for (const name of readdirSync(dir)) {
        const path = join(dir, name);
        if (statSync(path).isDirectory()) walk(path);
        else if (!name.endsWith('.test.ts') && readFileSync(path, 'utf8').includes('/history/')) {
          offenders.push(path);
        }
      }
    };
    walk(join(import.meta.dirname, '..'));

    expect(offenders).toEqual([]);
  });
});
