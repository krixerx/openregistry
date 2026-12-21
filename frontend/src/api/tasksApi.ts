/**
 * Typed client for the backend's task and service-model endpoints (`/api/tasks`,
 * `/api/services/{key}/model`) and the public service list. The browser never calls the engine.
 */

import { keycloak, ensureFreshToken } from '../auth/keycloak';
import { ApiError, call } from './apiError';
import { listServices } from './servicesApi';

/** A refusal from the task endpoints, or no answer from them. */
export class TasksApiError extends ApiError {}

/** A deployed process definition, surfaced in the UI as a "service". */
export interface ProcessDefinition {
  id: string;
  key: string;
  name: string | null;
  version: number;
}

/** A user task of the caller. */
export interface CamundaTask {
  id: string;
  name: string;
  created: string;
  processInstanceId: string;
  processDefinitionId: string;
  /** BPMN id of the user task, matching a user task step id in the service model. */
  taskDefinitionKey: string;
  /** The deployed Camunda form the task names (`camunda:formRef`), or null. */
  camundaFormRef: { key: string; binding: string; version: number | null } | null;
  assignee: string | null;
}

export type CamundaVariableType = 'String' | 'Integer' | 'Long' | 'Double' | 'Boolean' | 'Json';

/** A typed variable: `{ value, type }`; a `Json` value is a JSON-encoded string. */
export interface CamundaVariable {
  value: unknown;
  type: CamundaVariableType;
}

export type CamundaVariables = Record<string, CamundaVariable>;

/** One flow node of a service's BPMN model. */
export interface ModelStep {
  id: string;
  name: string | null;
  /** BPMN element name: "userTask", "exclusiveGateway", "endEvent", … */
  type: string;
  /** Id of the enclosing subprocess, or null. */
  subProcess: string | null;
  /** Target node id of the node's `default=` flow, or null. */
  defaultTarget: string | null;
}

/** A service's flow nodes and sequence flows, both in BPMN document order. */
export interface ServiceModel {
  key: string;
  name: string | null;
  steps: ModelStep[];
  flows: { source: string; target: string }[];
}

async function get<T>(path: string): Promise<T> {
  const token = keycloak.authenticated ? await ensureFreshToken() : null;
  const res = await call(
    TasksApiError,
    path,
    { cache: 'no-store', headers: token ? { Authorization: `Bearer ${token}` } : {} },
    (e) => `tasks unavailable (${e.httpStatus})`,
  );
  return (await res.json()) as T;
}

/**
 * The service's display name for a case. The definitions list holds only the
 * latest version of each process, so a case started on an older version is
 * matched by its key instead of falling back to the technical key.
 */
export function serviceNameFor(
  defs: Pick<ProcessDefinition, 'id' | 'key' | 'name'>[],
  definitionId: string,
  key: string,
): string {
  const def = defs.find((d) => d.id === definitionId) ?? defs.find((d) => d.key === key);
  return def?.name ?? key;
}

/** The latest version of every service. */
export function listProcessDefinitions(): Promise<ProcessDefinition[]> {
  return listServices();
}

/** The caller's open tasks, newest first. */
export function listTasks(): Promise<CamundaTask[]> {
  return get('/api/tasks');
}

/** The caller's open tasks of one case. */
export function listTasksByInstance(processInstanceId: string): Promise<CamundaTask[]> {
  return get(`/api/tasks?processInstanceId=${encodeURIComponent(processInstanceId)}`);
}

export function getTask(id: string): Promise<CamundaTask> {
  return get(`/api/tasks/${encodeURIComponent(id)}`);
}

/** The Camunda form deployed with the task's process. */
export function getDeployedForm(id: string): Promise<unknown> {
  return get(`/api/tasks/${encodeURIComponent(id)}/form`);
}

export function getServiceModel(key: string): Promise<ServiceModel> {
  return get(`/api/services/${encodeURIComponent(key)}/model`);
}
