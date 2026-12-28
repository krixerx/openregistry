import type { TFunction } from 'i18next';
import type { WorklistRow } from '../api/worklist';

type CaseIdentity = Pick<WorklistRow, 'processInstanceId' | 'businessKey'>;

/**
 * The case number, or `CASE-` and the first 8 characters of the case id for a service without
 * numbers.
 */
export function caseReference(t: TFunction, row: CaseIdentity): string {
  const key = row.businessKey?.trim();
  if (key) return key;
  return t('tasks:list.caseRef', { id: row.processInstanceId.slice(0, 8) });
}

/** `person:<id>` owns an assisted case until the person has an account. */
export function isUnlinkedOwner(id: string | null | undefined): boolean {
  return !!id && id.startsWith('person:');
}

/** From the case data, else the username. Never the `person:<id>` of someone without an account. */
export function applicantLabel(row: Pick<WorklistRow, 'applicantName' | 'startUserId'>): string {
  if (row.applicantName) return row.applicantName;
  const owner = row.startUserId;
  return owner && !isUnlinkedOwner(owner) ? owner : '';
}

/** By name or case number, in any case. An empty query matches all. */
export function matchesWorklistQuery(
  row: Pick<WorklistRow, 'applicantName' | 'businessKey'>,
  query: string,
): boolean {
  const q = query.trim().toLowerCase();
  if (!q) return true;
  if (row.applicantName.toLowerCase().includes(q)) return true;
  return !!row.businessKey && row.businessKey.toLowerCase().includes(q);
}

/**
 * Settled: it has an open task, has ended, waits or has an incident. Until then the engine is still
 * creating the next task.
 */
export function caseSettled(row: WorklistRow | undefined): boolean {
  if (!row) return true;
  return !!row.currentTask || row.endTime !== null || !!row.waitingOn || row.incidents.length > 0;
}

/** Gives up after `attempts` and returns the last rows. */
export async function refetchUntilSettled(
  fetchRows: () => Promise<WorklistRow[]>,
  processInstanceId: string,
  { attempts = 6, delayMs = 750 }: { attempts?: number; delayMs?: number } = {},
): Promise<WorklistRow[]> {
  let rows = await fetchRows();
  for (let i = 1; i < attempts; i++) {
    if (caseSettled(rows.find((r) => r.processInstanceId === processInstanceId))) break;
    await new Promise((resolve) => setTimeout(resolve, delayMs));
    rows = await fetchRows();
  }
  return rows;
}
