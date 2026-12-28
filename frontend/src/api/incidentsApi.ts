/** Client for `/api/backoffice/incidents`, the open incidents and their retry. */

import { keycloak, ensureFreshToken } from '../auth/keycloak';
import { ApiError, call } from './apiError';

export class IncidentsApiError extends ApiError {}

const BASE = '/api/backoffice/incidents';

export interface Incident {
  id: string;
  processDefinitionId: string;
  processInstanceId: string;
  incidentTimestamp: string;
  /** For example "failedJob". */
  incidentType: string;
  /** The BPMN step it happened in; null for the whole case. */
  activityId: string | null;
  incidentMessage: string | null;
  /** A failed job that `retryIncident` can start again. */
  retryable: boolean;
}

async function request(path: string, init?: RequestInit): Promise<Response> {
  const token = keycloak.authenticated ? await ensureFreshToken() : null;
  // Read again right after a retry, so it must not come from the cache.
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

/** Newest first. */
export async function listIncidents(): Promise<Incident[]> {
  return (await (await request('')).json()) as Incident[];
}

/** Gives the failed job one more attempt. */
export async function retryIncident(incidentId: string): Promise<void> {
  await request(`/${encodeURIComponent(incidentId)}/retry`, { method: 'POST' });
}
