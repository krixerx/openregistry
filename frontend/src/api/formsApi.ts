/**
 * Client for the form API, `/api/forms/**`: the values of a form, its draft, its submission and the
 * start of a case.
 */

import { keycloak, ensureFreshToken } from '../auth/keycloak';
import i18n from '../i18n';
import { ApiError, call } from './apiError';
import type { CamundaVariables } from './tasksApi';

export class FormsError extends ApiError {}

export interface TaskFormValues {
  /** Plain values by variable name; `Json` ones are already parsed. */
  values: Record<string, unknown>;
  /** The values include a saved draft. */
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

export async function getTaskFormValues(taskId: string): Promise<TaskFormValues> {
  const res = await request(`/tasks/${encodeURIComponent(taskId)}`);
  return (await res.json()) as TaskFormValues;
}

/** Not checked for completeness. */
export async function saveTaskDraft(taskId: string, variables: CamundaVariables): Promise<void> {
  if (Object.keys(variables).length === 0) return;
  await request(`/tasks/${encodeURIComponent(taskId)}/draft`, {
    method: 'PUT',
    body: JSON.stringify({ variables }),
  });
}

/** `already_submitted`, the answer to a retry whose first answer was lost, is a success too. */
export async function submitTask(taskId: string, variables: CamundaVariables): Promise<void> {
  await request(`/tasks/${encodeURIComponent(taskId)}`, {
    method: 'POST',
    body: JSON.stringify({ variables }),
  });
}

/** `variables` is only for a service with start fields. */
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

export async function getCaseFormValues(
  caseId: string,
  formId: string,
): Promise<Record<string, unknown>> {
  const res = await request(
    `/cases/${encodeURIComponent(caseId)}?form=${encodeURIComponent(formId)}`,
  );
  return ((await res.json()) as { values: Record<string, unknown> }).values;
}
