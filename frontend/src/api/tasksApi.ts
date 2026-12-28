/** Client for tasks, their forms, a service's flow and the public service list. */

import { keycloak, ensureFreshToken } from '../auth/keycloak';
import { ApiError, call } from './apiError';
import { listServices } from './servicesApi';

export class TasksApiError extends ApiError {}

/** What the portal calls a service. */
export interface ProcessDefinition {
  id: string;
  key: string;
  name: string | null;
  version: number;
}

export interface CamundaTask {
  id: string;
  name: string;
  created: string;
  processInstanceId: string;
  processDefinitionId: string;
  /** The BPMN id, the step id in the service model. */
  taskDefinitionKey: string;
  /** From `camunda:formRef`. */
  camundaFormRef: { key: string; binding: string; version: number | null } | null;
  assignee: string | null;
}

export type CamundaVariableType = 'String' | 'Integer' | 'Long' | 'Double' | 'Boolean' | 'Json';

/** A `Json` value is a JSON-encoded string. */
export interface CamundaVariable {
  value: unknown;
  type: CamundaVariableType;
}

export type CamundaVariables = Record<string, CamundaVariable>;

export interface ModelStep {
  id: string;
  name: string | null;
  /** "userTask", "exclusiveGateway", "endEvent" and so on. */
  type: string;
  subProcess: string | null;
  /** The target of its `default=` flow, or null. */
  defaultTarget: string | null;
}

/** Both in BPMN document order. */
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
 * `definitions` holds only the latest versions, so a case on an older one is matched by its key.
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
  return listServices();
}

/** Newest first. */
export function listTasks(): Promise<CamundaTask[]> {
  return get('/api/tasks');
}

export function listTasksByInstance(processInstanceId: string): Promise<CamundaTask[]> {
  return get(`/api/tasks?processInstanceId=${encodeURIComponent(processInstanceId)}`);
}

export function getTask(id: string): Promise<CamundaTask> {
  return get(`/api/tasks/${encodeURIComponent(id)}`);
}

export function getDeployedForm(id: string): Promise<unknown> {
  return get(`/api/tasks/${encodeURIComponent(id)}/form`);
}

export function getServiceModel(key: string): Promise<ServiceModel> {
  return get(`/api/services/${encodeURIComponent(key)}/model`);
}
