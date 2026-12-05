/**
 * Thin typed client for the CIB seven REST API (`/engine-rest`).
 *
 * The browser always calls the same-origin path `/engine-rest/...`; the Vite
 * dev server (vite.config.ts) and nginx (nginx.conf) proxy it to the backend.
 *
 * Requests carry a Keycloak-issued bearer token, which the engine validates
 * before any handler runs; a call without one gets 401. The landing page's
 * anonymous service list comes from the backend instead (servicesApi.ts).
 */

import { keycloak, ensureFreshToken } from '../auth/keycloak';
import i18n from '../i18n';
import { ApiError, call } from './apiError';

/** A refusal from the engine, or no answer from it. */
export class EngineError extends ApiError {}

const BASE = '/engine-rest';

/** A deployed process definition — surfaced in the UI as a "service". */
export interface ProcessDefinition {
  id: string;
  key: string;
  name: string | null;
  version: number;
}

/** A user task as returned by `GET /task`. */
export interface CamundaTask {
  id: string;
  name: string;
  created: string;
  processInstanceId: string;
  processDefinitionId: string;
  /** BPMN id of the user task — matches a <userTask> id in the model. */
  taskDefinitionKey: string;
  /** The deployed Camunda form the task names (`camunda:formRef`), or null. */
  camundaFormRef: { key: string; binding: string; version: number | null } | null;
  assignee: string | null;
}

export type CamundaVariableType =
  | 'String'
  | 'Integer'
  | 'Long'
  | 'Double'
  | 'Boolean'
  // CIB seven Spin Json. `value` is a JSON-encoded string; the engine
  // deserialises it via Spin and BPMN sees a SpinJsonNode (so JUEL
  // expressions like ${additionalOwners.elements()} work).
  | 'Json';

/** A CIB seven typed variable: `{ value, type }`. */
export interface CamundaVariable {
  value: unknown;
  type: CamundaVariableType;
}

export type CamundaVariables = Record<string, CamundaVariable>;

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const token = keycloak.authenticated ? await ensureFreshToken() : null;

  // `cache: 'no-store'` matters more than it looks. /engine-rest GETs don't
  // set Cache-Control: no-store, so the browser is free to serve a stale
  // response — particularly bad on the civil-servant worklist where we
  // refetch right after completing a task: an HTTP-cached response shows
  // the just-completed task as still pending until the user does a full
  // page reload. Forcing no-store closes that gap. Callers can still
  // override via `init.cache` if they ever want HTTP caching back.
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

/** Lists the latest version of every deployed process definition. */
/**
 * The service's display name for a case. The definitions list holds only the
 * latest version of each process, so a case started on an older version (a
 * draft kept across a redeploy, say) is matched by its key instead of falling
 * back to the technical key.
 */
export function serviceNameFor(
  defs: Pick<ProcessDefinition, 'id' | 'key' | 'name'>[],
  definitionId: string,
  key: string,
): string {
  const def = defs.find((d) => d.id === definitionId) ?? defs.find((d) => d.key === key);
  return def?.name ?? key;
}

export function listProcessDefinitions(): Promise<ProcessDefinition[]> {
  return request('/process-definition?latestVersion=true&sortBy=name&sortOrder=asc');
}

/** Fetches the raw BPMN XML of a process definition (used to read its tasks). */
export function getProcessDefinitionXml(key: string): Promise<{ id: string; bpmn20Xml: string }> {
  return request(`/process-definition/key/${key}/xml`);
}

/** Starts a new instance of the given process definition. */
export function startProcess(key: string): Promise<{ id: string }> {
  return request(`/process-definition/key/${key}/start`, {
    method: 'POST',
    body: JSON.stringify({}),
  });
}

/** Lists all open user tasks, newest first. */
export function listTasks(): Promise<CamundaTask[]> {
  return request('/task?sortBy=created&sortOrder=desc');
}

/** Lists the open tasks of a single process instance. */
export function listTasksByInstance(processInstanceId: string): Promise<CamundaTask[]> {
  return request(`/task?processInstanceId=${processInstanceId}`);
}

/** Fetches a single task, including its `camundaFormRef`. */
export function getTask(id: string): Promise<CamundaTask> {
  return request(`/task/${id}`);
}

/** The Camunda form deployed with the task's process, checked against the caller's task grant. */
export function getDeployedForm(id: string): Promise<unknown> {
  return request(`/task/${encodeURIComponent(id)}/deployed-form`);
}

/** Fetches the process variables visible to a task's form. */
export function getTaskVariables(id: string): Promise<CamundaVariables> {
  return request(`/task/${id}/form-variables?deserializeValues=false`);
}

/** Completes a task, writing the given typed variables into the process. */
export function completeTask(id: string, variables: CamundaVariables): Promise<void> {
  return request(`/task/${id}/complete`, {
    method: 'POST',
    body: JSON.stringify({ variables }),
  });
}

/**
 * Saves values the form holds so far as the task's local variables (a draft,
 * not checked for completeness); the form opens prefilled with them.
 */
export async function saveTaskDraft(id: string, variables: CamundaVariables): Promise<void> {
  if (Object.keys(variables).length === 0) return;
  await request(`/task/${id}/localVariables`, {
    method: 'POST',
    body: JSON.stringify({ modifications: variables }),
  });
}

/**
 * Sets a task's assignee. We call this just before completing an unassigned
 * group task so the case history records *who* acted, which ProcessTimeline
 * shows on the completed step. Without it, group tasks complete with a null
 * assignee.
 */
export function setTaskAssignee(id: string, userId: string): Promise<void> {
  return request(`/task/${id}/assignee`, {
    method: 'POST',
    body: JSON.stringify({ userId }),
  });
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
