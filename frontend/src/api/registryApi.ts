import { ApiError, call } from './apiError';

export type RegistryEntry = Record<string, unknown>;

/**
 * `GET /registry/<entity>` is the public `list_<entity>` of the domain registry, without a token.
 */
const REGISTRY_PATH = '/registry';

/** The id is in kebab-case, `test-books` for `list_test_books`. */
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
