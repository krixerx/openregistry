// @vitest-environment happy-dom
import { afterEach, describe, expect, it, vi } from 'vitest';
import { ApiError } from './apiError';
import { readRegistry } from './registryApi';

describe('readRegistry', () => {
  afterEach(() => vi.unstubAllGlobals());

  it('reads the public list at /registry/<entity>, hyphens as underscores, with no token', async () => {
    const fetchMock = vi.fn(async () => new Response(JSON.stringify([{ vin: 'X' }])));
    vi.stubGlobal('fetch', fetchMock);

    expect(await readRegistry('test-books')).toEqual([{ vin: 'X' }]);
    expect(fetchMock).toHaveBeenCalledWith('/registry/test_books', {
      headers: { Accept: 'application/json' },
    });
  });

  it('refuses an answer that is not a list', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => new Response(JSON.stringify({ message: 'x' }))),
    );
    await expect(readRegistry('vehicles')).rejects.toBeInstanceOf(ApiError);
  });

  it('refuses a refusal, such as an unknown registry', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => new Response(JSON.stringify({ code: 'PGRST202' }), { status: 404 })),
    );
    await expect(readRegistry('nothing')).rejects.toMatchObject({ httpStatus: 404 });
  });
});
