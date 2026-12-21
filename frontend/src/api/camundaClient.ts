/**
 * Typed client for the CIB seven REST API (`/engine-rest`), for the back office only: it works
 * only on the internal back-office ingress (`TasksPage`, `IncidentsPage`, `worklist.ts`; see
 * `BACKOFFICE` in `portal.ts`). The citizen build has no route to the engine and uses `/api`.
 * Requests carry the Keycloak Bearer token.
 */

import { keycloak, ensureFreshToken } from '../auth/keycloak';
import i18n from '../i18n';
import { ApiError, call } from './apiError';

/** A refusal from the engine, or no answer from it. */
export class EngineError extends ApiError {}

const BASE = '/engine-rest';

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const token = keycloak.authenticated ? await ensureFreshToken() : null;

  // no-store: a refetch right after an action must not be served from the HTTP cache.
  const res = await call(
    EngineError,
    BASE + path,
    {
      cache: 'no-store',
      ...init,
      headers: {
        'Content-Type': 'application/json',
        // The engine sets the case language from this when a case starts.
        'Accept-Language': i18n.resolvedLanguage ?? i18n.language,
        ...(token ? { Authorization: `Bearer ${token}` } : {}),
        ...(init?.headers ?? {}),
      },
    },
    (e) => `CIB seven REST ${e.httpStatus}: ${e.serverMessage}`,
  );

  // `complete` returns 204 No Content.
  if (res.status === 204) return undefined as T;
  const text = await res.text();
  return (text ? JSON.parse(text) : undefined) as T;
}

/** An open incident as returned by `GET /incident`. */
export interface Incident {
  id: string;
  processDefinitionId: string;
  processInstanceId: string;
  executionId: string;
  incidentTimestamp: string;
  /** e.g. "failedJob", "failedExternalTask". */
  incidentType: string;
  /** BPMN id of the activity that produced the incident (or null at process scope). */
  activityId: string | null;
  /**
   * Type-specific id: the failed job id for "failedJob", the external task id
   * for "failedExternalTask". This is the id we PUT retries to.
   */
  configuration: string | null;
  incidentMessage: string | null;
}

/**
 * Lists open incidents, newest first. Pass `processDefinitionId` to scope to
 * a single service.
 */
export function listIncidents(processDefinitionId?: string): Promise<Incident[]> {
  const qs = new URLSearchParams({
    sortBy: 'incidentTimestamp',
    sortOrder: 'desc',
  });
  if (processDefinitionId) qs.set('processDefinitionId', processDefinitionId);
  return request(`/incident?${qs}`);
}

/** Returns the number of active process instances for a service. */
export function countActiveProcessInstances(
  processDefinitionId: string,
): Promise<{ count: number }> {
  return request(`/process-instance/count?processDefinitionId=${processDefinitionId}&active=true`);
}

/**
 * Resets a failed job's retry counter so the job executor will pick it up
 * again. For a "failedJob" incident, pass `incident.configuration` as `jobId`.
 */
export function setJobRetries(jobId: string, retries: number): Promise<void> {
  return request(`/job/${jobId}/retries`, {
    method: 'PUT',
    body: JSON.stringify({ retries }),
  });
}
