import type { TFunction } from 'i18next';
import type { WorklistRow } from '../api/camundaClient';

type CaseIdentity = Pick<WorklistRow, 'processInstanceId' | 'businessKey'>;

/**
 * The reference a civil servant reads and quotes for a case: the engine-minted
 * case number (business key, e.g. `ER000001`) when the service has the
 * `caseNumber` feature, otherwise `CASE-` plus the first 8 characters of the
 * process instance id.
 */
export function caseReference(t: TFunction, row: CaseIdentity): string {
  const key = row.businessKey?.trim();
  if (key) return key;
  return t('tasks:list.caseRef', { id: row.processInstanceId.slice(0, 8) });
}

/**
 * Worklist search: matches the applicant name or the case number, both
 * case-insensitively. An empty query matches every row.
 */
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
 * After a task is completed the next user task of the same case may not exist
 * yet: async continuations (case number, document moves, notifications) run on
 * the job executor first. The case is settled once it has a user task again,
 * has ended, waits on a receive task, or is stuck on an incident.
 */
export function caseSettled(row: WorklistRow | undefined): boolean {
  if (!row) return true;
  return !!row.currentTask || row.endTime !== null || !!row.waitingOn || row.incidents.length > 0;
}

/**
 * Re-fetches the worklist until the given case is settled, so the case panel
 * can show the case's next task instead of the stale completed one. Returns
 * the last fetched rows; gives up after `attempts` fetches.
 */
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
