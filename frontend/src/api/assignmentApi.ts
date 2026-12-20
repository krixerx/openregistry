/**
 * Typed client for `/api/admin/assignment`, the administrator's view of
 * automatic reviewer assignment. The backend answers only the
 * `openregistry-admin` realm role.
 */

import { keycloak, ensureFreshToken } from '../auth/keycloak';
import { ApiError, call } from './apiError';

export interface AssignmentService {
  key: string;
  name: string | null;
  automatic: boolean;
}

export interface AssignmentReviewer {
  username: string;
  available: boolean;
  maxOpen: number;
  openTasks: number;
  completedInWindow: number;
  configured: boolean;
}

export interface AssignmentDecision {
  stepId: string;
  processInstanceId: string;
  caseNumber: string | null;
  serviceKey: string | null;
  taskName: string | null;
  assignee: string | null;
  reason: string;
  decidedAt: string;
}

export interface AssignmentOverview {
  reviewerGroup: string;
  windowDays: number;
  defaultMaxOpen: number;
  services: AssignmentService[];
  reviewers: AssignmentReviewer[];
  recent: AssignmentDecision[];
}

export class AssignmentApiError extends ApiError {}

async function authHeaders(): Promise<Record<string, string>> {
  const token = keycloak.authenticated ? await ensureFreshToken() : null;
  return token ? { Authorization: `Bearer ${token}` } : {};
}

export async function fetchAssignment(): Promise<AssignmentOverview> {
  const res = await call(AssignmentApiError, '/api/admin/assignment', {
    cache: 'no-store',
    headers: await authHeaders(),
  });
  return (await res.json()) as AssignmentOverview;
}

async function put(path: string, body: unknown): Promise<void> {
  await call(AssignmentApiError, `/api/admin/assignment/${path}`, {
    method: 'PUT',
    headers: { ...(await authHeaders()), 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  });
}

export function setServiceAutomatic(key: string, automatic: boolean): Promise<void> {
  return put(`services/${encodeURIComponent(key)}`, { automatic });
}

export function saveReviewer(
  username: string,
  settings: { available: boolean; maxOpen: number },
): Promise<void> {
  return put(`reviewers/${encodeURIComponent(username)}`, settings);
}
