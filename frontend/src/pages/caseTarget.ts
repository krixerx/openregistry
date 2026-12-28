import type { CaseSummary } from '../api/caseHistoryApi';
import type { CamundaTask } from '../api/tasksApi';

/** The same in both services. */
export const PAYMENT_ACTIVITY_ID = 'Task_WaitForPayment';

export interface CaseTarget {
  to: string;
  /** Ask for the pay link first; `to` is the fallback. */
  pay: boolean;
}

/** What a case opens on My cases. */
export function caseTarget(c: CaseSummary, username: string, openTasks: CamundaTask[]): CaseTarget {
  const step = c.status === 'running' ? c.openStep : null;
  // From the engine, because the case history may lag behind.
  const task =
    step?.kind === 'user' && step.assignee === username
      ? openTasks.find(
          (t) => t.processInstanceId === c.processInstanceId && t.assignee === username,
        )
      : undefined;
  return {
    to: task ? `/tasks/${task.id}` : `/processes/${c.processInstanceId}`,
    pay: step?.kind === 'wait' && step.taskKey === PAYMENT_ACTIVITY_ID,
  };
}
