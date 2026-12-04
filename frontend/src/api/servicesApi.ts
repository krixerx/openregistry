import { ApiError, call } from './apiError';
import type { ProcessDefinition } from './camundaClient';

export class ServicesApiError extends ApiError {}

/**
 * The services an applicant can start, for the landing page. Anonymous: the
 * backend serves the list at `/api/public/services`, since `/engine-rest`
 * takes no call without a token.
 */
export async function listServices(): Promise<ProcessDefinition[]> {
  const res = await call(
    ServicesApiError,
    '/api/public/services',
    { cache: 'no-store' },
    (e) => `services unavailable (${e.httpStatus})`,
  );
  return (await res.json()) as ProcessDefinition[];
}
