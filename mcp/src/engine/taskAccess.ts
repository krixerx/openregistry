/**
 * Who may submit a task: its assignee or a candidate, as in the backend. Checked here too, so a
 * refusal names its reason.
 */

export type TaskAccess =
  'submit' | 'claim_then_submit' | 'TASK_ASSIGNED_TO_OTHER' | 'NOT_A_CANDIDATE';

/** Also finds a task that is already assigned. */
export function candidateQuery(taskId: string, username: string): Record<string, string> {
  return { taskId, candidateUser: username, includeAssignedTasks: 'true' };
}

export function taskAccess(
  assignee: string | null,
  username: string,
  candidateCount: number,
): TaskAccess {
  if (assignee === username) return 'submit';
  if (candidateCount === 0) return assignee ? 'TASK_ASSIGNED_TO_OTHER' : 'NOT_A_CANDIDATE';
  return assignee ? 'submit' : 'claim_then_submit';
}
