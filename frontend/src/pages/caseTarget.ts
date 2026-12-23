import type { CaseSummary } from '../api/caseHistoryApi';
import type { CamundaTask } from '../api/tasksApi';

/** The payment wait state in both shipped BPMNs. */
export const PAYMENT_ACTIVITY_ID = 'Task_WaitForPayment';

export interface CaseTarget {
  to: string;
  /** The case waits for the fee: ask for the pay link, with `to` as the fallback. */
  pay: boolean;
}

/** Where the applicant acts on a case: what its row on My cases opens. */
export function caseTarget(c: CaseSummary, username: string, openTasks: CamundaTask[]): CaseTarget {
  const step = c.status === 'running' ? c.openStep : null;
  // The engine's own task id: the record may lag a just-completed task.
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
