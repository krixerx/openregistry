import { ApiError, call } from './apiError';

/** A registry row as the list returns it. */
export type RegistryEntry = Record<string, unknown>;

/** `GET /registry/<entity>` is PostgREST's `list_<entity>`; nginx drops any token sent with it. */
const REGISTRY_PATH = '/registry';

/** The registry's rows; its id names the function with `-` as `_` (`test-books` → `test_books`). */
export async function readRegistry(registry: string): Promise<RegistryEntry[]> {
  const name = encodeURIComponent(registry.replace(/-/g, '_'));
  const res = await call(ApiError, `${REGISTRY_PATH}/${name}`, {
    headers: { Accept: 'application/json' },
  });
  const rows: unknown = await res.json();
  if (!Array.isArray(rows)) {
    throw new ApiError({ httpStatus: res.status, serverMessage: 'the registry answered no list' });
  }
  return rows as RegistryEntry[];
}
