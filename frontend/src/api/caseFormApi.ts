import { keycloak, ensureFreshToken } from '../auth/keycloak';
import { ApiError, call } from './apiError';

export class CaseFormError extends ApiError {}

/**
 * The form of a case's last completed task, from the case's own process version. Applicants cannot
 * read deployments, so the backend does.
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
