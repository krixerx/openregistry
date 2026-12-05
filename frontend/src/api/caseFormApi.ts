import { keycloak, ensureFreshToken } from '../auth/keycloak';
import { ApiError, call } from './apiError';

/** A refusal from the case form endpoint, or no answer from it. */
export class CaseFormError extends ApiError {}

/**
 * The Camunda form of a case's last completed task, from the case's own
 * process version. Applicants cannot read deployments in the engine, so the
 * backend reads it after checking the caller may see the case (404 otherwise).
 */
export async function getLastForm(processInstanceId: string): Promise<unknown> {
  const token = keycloak.authenticated ? await ensureFreshToken() : null;
  const res = await call(
    CaseFormError,
    `/api/cases/${encodeURIComponent(processInstanceId)}/last-form`,
    { headers: token ? { Authorization: `Bearer ${token}` } : {} },
    (e) => `case form unavailable (${e.httpStatus})`,
  );
  return res.json();
}
