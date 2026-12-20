/**
 * Who may submit a task through the backend's form gateway: its assignee, or a candidate of it
 * whether it is assigned or not. The same rule the gateway enforces, so a refusal names its cause.
 */

export type TaskAccess =
  'submit' | 'claim_then_submit' | 'TASK_ASSIGNED_TO_OTHER' | 'NOT_A_CANDIDATE';

/** The engine query that counts the caller among the task's candidates, assigned or not. */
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
