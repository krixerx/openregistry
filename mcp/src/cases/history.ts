/**
 * Reads the caller's cases from the backend, and from them the values the profile tools suggest.
 */
import { businessRequest, type EngineEnvelope } from '../engine/client.js';

export interface CaseSummary {
  processInstanceId: string;
  caseNumber: string | null;
  serviceKey: string;
  processDefinitionId: string;
  startedBy: string;
  status: 'running' | 'completed' | 'cancelled';
  outcome: string | null;
  startedAt: string;
  endedAt: string | null;
}

export interface CaseHistory extends CaseSummary {
  data: Record<string, unknown>;
}

interface CasePage {
  items: CaseSummary[];
  total: number;
  page: number;
  size: number;
}

export interface RecentValue {
  value: unknown;
  type: string;
  sourceProcessInstanceId: string;
  sourceService: string;
}

type Failure = Omit<EngineEnvelope, 'data'> & { ok: false };

/** Each case read costs a call to the backend. */
export const MAX_CASES_READ = 20;
export const MAX_VALUE_LENGTH = 300;
export const MAX_VARIABLES = 50;
const EXCLUDED_NAMES = new Set([
  'initiator',
  'onBehalfOf',
  'assistedBy',
  'applicantCode',
  'personSnapshot',
]);

/** Newest first; the backend gives at most 200. */
export async function listMyCases(
  bearer: string,
  size = 200,
): Promise<{ ok: true; total: number; items: CaseSummary[] } | Failure> {
  const result = await businessRequest<CasePage>('/api/cases', {
    bearer,
    query: { page: '0', size: String(size) },
  });
  if (!result.ok) return { ...result, ok: false };
  return { ok: true, total: result.data?.total ?? 0, items: result.data?.items ?? [] };
}

/** Null on 404, also for a case of someone else. */
export async function getCaseHistory(
  bearer: string,
  processInstanceId: string,
): Promise<{ ok: true; history: CaseHistory | null } | Failure> {
  const result = await businessRequest<CaseHistory>(
    `/api/cases/${encodeURIComponent(processInstanceId)}/history`,
    { bearer },
  );
  if (result.ok) return { ok: true, history: result.data ?? null };
  if (result.status === 404) return { ok: true, history: null };
  return { ...result, ok: false };
}

/**
 * The newest value of each name. With `variableName` only of that one; without it only simple
 * values, at most MAX_VARIABLES.
 */
export async function collectRecentValues(
  bearer: string,
  variableName?: string,
): Promise<
  { ok: true; total: number; casesRead: number; values: Record<string, RecentValue> } | Failure
> {
  const cases = await listMyCases(bearer, MAX_CASES_READ);
  if (!cases.ok) return cases;

  const values: Record<string, RecentValue> = Object.create(null);
  let casesRead = 0;
  for (const summary of cases.items.slice(0, MAX_CASES_READ)) {
    const result = await getCaseHistory(bearer, summary.processInstanceId);
    if (!result.ok) return result;
    if (!result.history) continue;
    casesRead++;
    addValues(values, result.history, variableName);
    const full = variableName
      ? variableName in values
      : Object.keys(values).length >= MAX_VARIABLES;
    if (full) break;
  }
  return { ok: true, total: cases.total, casesRead, values };
}

function addValues(
  values: Record<string, RecentValue>,
  history: CaseHistory,
  variableName?: string,
): void {
  for (const [name, value] of Object.entries(history.data ?? {})) {
    if (name in values) continue;
    if (variableName !== undefined) {
      if (name !== variableName || value === null || value === undefined) continue;
    } else {
      if (Object.keys(values).length >= MAX_VARIABLES) return;
      if (EXCLUDED_NAMES.has(name) || name.startsWith('pending')) continue;
      if (!isProfileScalar(value)) continue;
    }
    values[name] = {
      value,
      type: typeOf(value),
      sourceProcessInstanceId: history.processInstanceId,
      sourceService: history.serviceKey,
    };
  }
}

function isProfileScalar(value: unknown): boolean {
  if (typeof value === 'string') return value.length <= MAX_VALUE_LENGTH;
  return typeof value === 'number' || typeof value === 'boolean';
}

function typeOf(value: unknown): string {
  if (Array.isArray(value)) return 'Array';
  if (typeof value === 'object' && value !== null) return 'Object';
  return typeof value === 'string' ? 'String' : typeof value === 'number' ? 'Number' : 'Boolean';
}
