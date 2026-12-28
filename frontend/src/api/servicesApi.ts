import { ApiError, call } from './apiError';
import type { ProcessDefinition } from './tasksApi';

export class ServicesApiError extends ApiError {}

/** The services an applicant can start. Works without signing in. */
export async function listServices(): Promise<ProcessDefinition[]> {
  const res = await call(
    ServicesApiError,
    '/api/public/services',
    { cache: 'no-store' },
    (e) => `services unavailable (${e.httpStatus})`,
  );
  return (await res.json()) as ProcessDefinition[];
}
