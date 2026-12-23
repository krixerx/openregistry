import { keycloak, ensureFreshToken } from '../auth/keycloak';
import { ApiError, call } from './apiError';
import type { Contact } from './personsApi';

/** A refusal from the case history endpoints, or no answer from them. */
export class CaseHistoryError extends ApiError {}

/** One human step of a case: a user task, or a wait state a person acts on. */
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
  /** The `decision` the step ended with (`approve`, `sendback`), when it had one. */
  outcome: string | null;
  /** Who completed the step: a civil servant when they filled an owner's form. */
  completedBy?: string | null;
}

export interface CaseSummary {
  processInstanceId: string;
  caseNumber: string | null;
  /** The process definition key. */
  serviceKey: string;
  processDefinitionId: string;
  startedBy: string;
  status: 'running' | 'completed' | 'cancelled';
  /** The end activity id of a completed case. */
  outcome: string | null;
  startedAt: string;
  endedAt: string | null;
  openStep: CaseStep | null;
  /** Distinct tasks done; goes down when the case returns to an earlier one. */
  stepsDone: number;
  sendBackReason: string | null;
  applicantName: string | null;
  /** The civil servant who started the case for the person; null for a self-started case. */
  assistedBy: string | null;
  /** The person's contacts at the start; only for assisted cases. */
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

/** How many of the newest cases the worklist shows whatever their status. */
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

/** The signed-in user's own cases, newest first; follows the pages until all are read. */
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
 * Every running case plus the newest others, newest first (civil servants and admins only), so a
 * case that has waited long is never cut off by newer ones.
 */
export async function listReviewCases(): Promise<CaseSummary[]> {
  const [recent, running] = await Promise.all([
    get<CasePage>(`/api/review/cases?page=0&size=${RECENT_CASES}`),
    listRunningCases(),
  ]);
  // The running copy was read last where a case is in both; a page shift can repeat one too.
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
