import { listIncidents, type Incident } from './camundaClient';
import { listProcessDefinitions, listTasks, serviceNameFor } from './tasksApi';
import { listReviewCases, type CaseSummary } from './caseHistoryApi';
import type { Contact } from './personsApi';

/** A row in the civil-servant worklist: a case from the case history with the engine's live facts joined on. */
export interface WorklistRow {
  processInstanceId: string;
  processDefinitionId: string;
  processDefinitionKey: string;
  serviceName: string;
  /** Case number (e.g. `ER000001`); null for services without the `caseNumber` feature. */
  businessKey: string | null;
  /** "First Last" from the case data, or empty if neither is set. */
  applicantName: string;
  /** Keycloak username of the case owner; `person:<id>` for an assisted case not yet linked to an account. */
  startUserId: string | null;
  startTime: string;
  endTime: string | null;
  /**
   * Decision-state of the case for civil-servant filtering. `incident` takes
   * precedence over `pending` when at least one open incident exists.
   */
  status: 'pending' | 'corrections' | 'incident' | 'confirmed' | 'rejected';
  /** The open user task, with the id the engine claims it by; null if none. */
  currentTask: {
    id: string;
    name: string;
    taskDefinitionKey: string;
    assignee: string | null;
  } | null;
  /** The wait state the case is parked on when there is no open user task. */
  waitingOn: { activityId: string; name: string } | null;
  /** Open incidents on the case (mostly failedJob from service tasks). Empty when healthy. */
  incidents: Incident[];
  /**
   * Running and no user step completed yet: the applicant started the case but
   * has not submitted the first form. A send-back loop reopens the first task
   * as a later step, so only the case's first step counts.
   */
  isDraft: boolean;
  /** Parked on the fee-payment wait; nothing for the back office until the callback. */
  awaitingPayment: boolean;
  /** The civil servant who started the case for the person; null for a self-started case. */
  assistedBy: string | null;
  /** The person's contacts at the start; null for a self-started case. */
  ownerContacts: Contact[] | null;
}

/** Payment waits are named "Wait…Payment" (`Task_WaitForPayment` in both shipped services). */
const PAYMENT_WAIT_ID = /wait\w*payment/i;

/**
 * Maps a case to the worklist status.
 *
 *   running + ≥1 open incident            → incident
 *   running, sent back for corrections    → corrections
 *   running                               → pending
 *   ended with an outcome naming `reject` → rejected
 *   any other end                         → confirmed
 *
 * Default-confirmed, with rejection only on an explicit `Reject`-named end
 * event: the shipped services have no rejected end, and the vehicle service's
 * reminder branch can also end the case at `EndEvent_ReminderSent`.
 */
export function statusFor(
  c: Pick<CaseSummary, 'status' | 'outcome' | 'sendBackReason' | 'startedBy' | 'openStep'>,
  hasIncidents: boolean,
): WorklistRow['status'] {
  if (c.status === 'running') {
    if (hasIncidents) return 'incident';
    const step = c.openStep;
    const sentBack =
      !!step &&
      step.kind === 'user' &&
      step.assignee === c.startedBy &&
      !!c.sendBackReason &&
      c.sendBackReason.trim() !== '';
    return sentBack ? 'corrections' : 'pending';
  }
  if (c.outcome && /reject/i.test(c.outcome)) return 'rejected';
  return 'confirmed';
}

/**
 * Builds the civil-servant worklist from the backend's case list. Only what
 * the record cannot know comes from the engine: the open task's id for
 * claiming (runtime tasks) and the open incidents.
 */
export async function listWorklist(maxResults = 100): Promise<WorklistRow[]> {
  const [defs, page, incidents, tasks] = await Promise.all([
    listProcessDefinitions(),
    listReviewCases(maxResults),
    listIncidents(),
    listTasks(),
  ]);

  const incidentsByCase = new Map<string, Incident[]>();
  for (const inc of incidents) {
    const list = incidentsByCase.get(inc.processInstanceId);
    if (list) list.push(inc);
    else incidentsByCase.set(inc.processInstanceId, [inc]);
  }

  // The tasks arrive newest first; the oldest open one is the case's current task.
  const taskByCase = new Map<string, (typeof tasks)[number]>();
  for (const t of tasks) taskByCase.set(t.processInstanceId, t);

  return page.items.map((c): WorklistRow => {
    const running = c.status === 'running';
    const caseIncidents = incidentsByCase.get(c.processInstanceId) ?? [];
    const task = running ? taskByCase.get(c.processInstanceId) : undefined;
    const currentTask = task
      ? {
          id: task.id,
          name: task.name,
          taskDefinitionKey: task.taskDefinitionKey,
          assignee: task.assignee,
        }
      : null;
    const step = c.openStep;
    const waitingOn =
      running && !currentTask && step?.kind === 'wait'
        ? { activityId: step.taskKey, name: step.name }
        : null;

    return {
      processInstanceId: c.processInstanceId,
      processDefinitionId: c.processDefinitionId,
      processDefinitionKey: c.serviceKey,
      serviceName: serviceNameFor(defs, c.processDefinitionId, c.serviceKey),
      businessKey: c.caseNumber,
      applicantName: c.applicantName ?? '',
      startUserId: c.startedBy,
      startTime: c.startedAt,
      endTime: c.endedAt,
      status: statusFor(c, caseIncidents.length > 0),
      currentTask,
      waitingOn,
      incidents: caseIncidents,
      isDraft: running && step?.kind === 'user' && step.position === 0,
      awaitingPayment: !!waitingOn && PAYMENT_WAIT_ID.test(waitingOn.activityId),
      assistedBy: c.assistedBy ?? null,
      ownerContacts: c.ownerContacts ?? null,
    };
  });
}
