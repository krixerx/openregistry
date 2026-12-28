import { keycloak, ensureFreshToken } from '../auth/keycloak';
import { ApiError, call } from './apiError';
import type { Contact } from './personsApi';

export class CaseHistoryError extends ApiError {}

/** A user task, or a wait for a person or another system. */
export interface CaseStep {
  stepId: string;
  position: number;
  kind: 'user' | 'wait';
  taskKey: string;
  name: string;
  formRef: string | null;
  status: 'open' | 'completed' | 'cancelled';
  assignee: string | null;
  candidateGroup: string | null;
  createdAt: string;
  assignedAt: string | null;
  endedAt: string | null;
  /** The `decision` it ended with (`approve`, `sendback`), if any. */
  outcome: string | null;
  /** A civil servant when they filled the form for the owner. */
  completedBy?: string | null;
}

export interface CaseSummary {
  processInstanceId: string;
  caseNumber: string | null;
  serviceKey: string;
  processDefinitionId: string;
  startedBy: string;
  status: 'running' | 'completed' | 'cancelled';
  /** The id of the end event, once completed. */
  outcome: string | null;
  startedAt: string;
  endedAt: string | null;
  openStep: CaseStep | null;
  /** Distinct tasks done; goes down when the case returns to an earlier one. */
  stepsDone: number;
  sendBackReason: string | null;
  applicantName: string | null;
  /** The civil servant who started it for the person, or null. */
  assistedBy: string | null;
  /** As they were at the start; only for assisted cases. */
  ownerContacts: Contact[] | null;
}

export interface CaseHistory extends CaseSummary {
  caseLanguage: string | null;
  data: Record<string, unknown>;
  steps: CaseStep[];
}

export interface CasePage {
  items: CaseSummary[];
  total: number;
  page: number;
  size: number;
}

/** How many of the newest cases the worklist shows, whatever their status. */
export const RECENT_CASES = 100;

/** The server's largest page. */
export const MAX_PAGE_SIZE = 200;

async function get<T>(path: string): Promise<T> {
  const token = keycloak.authenticated ? await ensureFreshToken() : null;
  const res = await call(
    CaseHistoryError,
    path,
    { cache: 'no-store', headers: token ? { Authorization: `Bearer ${token}` } : {} },
    (e) => `case history unavailable (${e.httpStatus})`,
  );
  return (await res.json()) as T;
}

/** All of them, newest first. */
export async function listMyCases(): Promise<CaseSummary[]> {
  const items: CaseSummary[] = [];
  for (let page = 0; ; page++) {
    const body = await get<CasePage>(`/api/cases?page=${page}&size=${MAX_PAGE_SIZE}`);
    items.push(...body.items);
    if (body.items.length === 0 || items.length >= body.total) return items;
  }
}

export async function countMyCases(): Promise<number> {
  return (await get<{ count: number }>('/api/cases/count')).count;
}

/**
 * Every running case and the newest others, newest first, so newer cases never push out one that
 * has waited long.
 */
export async function listReviewCases(): Promise<CaseSummary[]> {
  const [recent, running] = await Promise.all([
    get<CasePage>(`/api/review/cases?page=0&size=${RECENT_CASES}`),
    listRunningCases(),
  ]);
  // The running copy was read last, so it wins.
  const byId = new Map([...recent.items, ...running].map((c) => [c.processInstanceId, c]));
  return [...byId.values()].sort((a, b) => Date.parse(b.startedAt) - Date.parse(a.startedAt));
}

async function listRunningCases(): Promise<CaseSummary[]> {
  const items: CaseSummary[] = [];
  for (let page = 0; ; page++) {
    const body = await get<CasePage>(
      `/api/review/cases?status=running&page=${page}&size=${MAX_PAGE_SIZE}`,
    );
    items.push(...body.items);
    if (body.items.length === 0 || items.length >= body.total) return items;
  }
}

export function getCaseHistory(processInstanceId: string): Promise<CaseHistory> {
  return get(`/api/cases/${encodeURIComponent(processInstanceId)}/history`);
}
