/**
 * The back office's open engine incidents and their retry, through the backend
 * (`/api/backoffice/incidents`). Civil servants only, through the back-office ingress.
 */

import { keycloak, ensureFreshToken } from '../auth/keycloak';
import { ApiError, call } from './apiError';

/** A refusal from the incident endpoints, or no answer from them. */
export class IncidentsApiError extends ApiError {}

const BASE = '/api/backoffice/incidents';

/** An open incident. */
export interface Incident {
  id: string;
  processDefinitionId: string;
  processInstanceId: string;
  incidentTimestamp: string;
  /** e.g. "failedJob", "failedExternalTask". */
  incidentType: string;
  /** BPMN id of the activity that produced the incident (or null at process scope). */
  activityId: string | null;
  incidentMessage: string | null;
  /** Whether it is a failed job that `retryIncident` can restart. */
  retryable: boolean;
}

async function request(path: string, init?: RequestInit): Promise<Response> {
  const token = keycloak.authenticated ? await ensureFreshToken() : null;
  // no-store: a refetch right after a retry must not be served from the HTTP cache.
  return call(
    IncidentsApiError,
    BASE + path,
    {
      cache: 'no-store',
      ...init,
      headers: token ? { Authorization: `Bearer ${token}` } : {},
    },
    (e) => `incidents unavailable (${e.httpStatus})`,
  );
}

/** Lists the open incidents, newest first. */
export async function listIncidents(): Promise<Incident[]> {
  return (await (await request('')).json()) as Incident[];
}

/** Gives the incident's failed job one more attempt. */
export async function retryIncident(incidentId: string): Promise<void> {
  await request(`/${encodeURIComponent(incidentId)}/retry`, { method: 'POST' });
}
