/**
 * Client for the backend's generic form API (`/api/forms/**`): the values a task form renders,
 * its draft, its submission, starting a case and the read-only values of a case.
 */

import { keycloak, ensureFreshToken } from '../auth/keycloak';
import i18n from '../i18n';
import { ApiError, call } from './apiError';
import type { CamundaVariables } from './camundaClient';

/** A refusal from the form API, or no answer from it. */
export class FormsError extends ApiError {}

export interface TaskFormValues {
  /** Plain JSON values by variable name; Json-typed variables are already parsed. */
  values: Record<string, unknown>;
  /** True when the values include a saved draft. */
  draft: boolean;
}

async function request(path: string, init: RequestInit = {}): Promise<Response> {
  const token = keycloak.authenticated ? await ensureFreshToken() : null;
  return call(
    FormsError,
    `/api/forms${path}`,
    {
      cache: 'no-store',
      ...init,
      headers: {
        ...(init.body ? { 'Content-Type': 'application/json' } : {}),
        'Accept-Language': i18n.resolvedLanguage ?? i18n.language,
        ...(token ? { Authorization: `Bearer ${token}` } : {}),
      },
    },
    (e) => `forms API ${e.httpStatus}: ${e.serverMessage}`,
  );
}

/** The values to render a task's form. */
export async function getTaskFormValues(taskId: string): Promise<TaskFormValues> {
  const res = await request(`/tasks/${encodeURIComponent(taskId)}`);
  return (await res.json()) as TaskFormValues;
}

/** Saves the values the form holds so far; not checked for completeness. */
export async function saveTaskDraft(taskId: string, variables: CamundaVariables): Promise<void> {
  if (Object.keys(variables).length === 0) return;
  await request(`/tasks/${encodeURIComponent(taskId)}/draft`, {
    method: 'PUT',
    body: JSON.stringify({ variables }),
  });
}

/**
 * Submits a task. The backend answers 200 `already_submitted` for a retry of a completion whose
 * answer was lost; that is a success here.
 */
export async function submitTask(taskId: string, variables: CamundaVariables): Promise<void> {
  await request(`/tasks/${encodeURIComponent(taskId)}`, {
    method: 'POST',
    body: JSON.stringify({ variables }),
  });
}

/** Starts a case; `variables` is only for a service that still has start fields. */
export async function startCase(
  processKey: string,
  variables?: CamundaVariables,
): Promise<{ id: string }> {
  const res = await request(`/processes/${encodeURIComponent(processKey)}/start`, {
    method: 'POST',
    body: JSON.stringify(variables && Object.keys(variables).length > 0 ? { variables } : {}),
  });
  return (await res.json()) as { id: string };
}

/** The read-only values of a case for one form. */
export async function getCaseFormValues(
  caseId: string,
  formId: string,
): Promise<Record<string, unknown>> {
  const res = await request(
    `/cases/${encodeURIComponent(caseId)}?form=${encodeURIComponent(formId)}`,
  );
  return ((await res.json()) as { values: Record<string, unknown> }).values;
}
