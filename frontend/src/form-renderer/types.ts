import type { CamundaTask, CamundaVariables } from '../api/tasksApi';

/** What a task form gets. A read-only form shows a finished step. */
export interface FormProps {
  task: CamundaTask;
  /** Plain values, without their types. */
  data: Record<string, unknown>;
  /** `false` means refused, so the form goes on saving drafts. */
  onComplete: (variables: CamundaVariables) => Promise<void | boolean>;
  submitting: boolean;
  /** No inputs and no actions. */
  readOnly?: boolean;
}
