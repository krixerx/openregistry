/**
 * Why the backend refused a submit. It answers 404 to anyone but the assignee or a candidate, and
 * the agent needs the reason.
 */

export interface SubmitRefusal {
  status: 404;
  code: 'TASK_ASSIGNED_TO_OTHER' | 'NOT_A_CANDIDATE';
  message: string;
  retryable: false;
}

/** `assignee` is the one the task had when the caller could still read it. */
export function submitRefusal(
  status: number,
  assignee: string | null,
  username: string | undefined,
): SubmitRefusal | null {
  if (status !== 404 || assignee === username) return null;
  if (assignee) {
    return {
      status: 404,
      code: 'TASK_ASSIGNED_TO_OTHER',
      message:
        'This task is assigned to another user and you are not one of its candidates, so nothing was submitted. Tell the user; do not retry.',
      retryable: false,
    };
  }
  return {
    status: 404,
    code: 'NOT_A_CANDIDATE',
    message:
      'You are not a candidate for this task (it belongs to another group or user), so nothing was submitted. Tell the user; do not retry.',
    retryable: false,
  };
}
