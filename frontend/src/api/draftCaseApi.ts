import { keycloak, ensureFreshToken } from '../auth/keycloak';
import { ApiError, call } from './apiError';

export class DraftCaseError extends ApiError {}

async function authHeaders(): Promise<Record<string, string>> {
  const token = keycloak.authenticated ? await ensureFreshToken() : null;
  return token ? { Authorization: `Bearer ${token}` } : {};
}

/** The caller's cases with no task completed yet. */
export async function listDraftCaseIds(): Promise<Set<string>> {
  const res = await call(
    DraftCaseError,
    '/api/cases/drafts',
    { headers: await authHeaders() },
    (e) => `drafts unavailable (${e.httpStatus})`,
  );
  const body = (await res.json()) as { processInstanceIds: string[] };
  return new Set(body.processInstanceIds);
}

/** Refused with 409 once a form has been submitted. */
export async function deleteDraftCase(processInstanceId: string): Promise<void> {
  await call(
    DraftCaseError,
    `/api/cases/${encodeURIComponent(processInstanceId)}`,
    { method: 'DELETE', headers: await authHeaders() },
    (e) => `delete failed (${e.httpStatus})`,
  );
}
