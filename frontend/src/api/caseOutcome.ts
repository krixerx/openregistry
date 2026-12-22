import type { CaseSummary } from './caseHistoryApi';

/** Whether a case ended approved, from the end event every service names `EndEvent_Approved`. */
export function isApproved(c: Pick<CaseSummary, 'status' | 'outcome'>): boolean {
  return c.status === 'completed' && c.outcome === 'EndEvent_Approved';
}
