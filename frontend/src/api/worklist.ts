import { listIncidents, type Incident } from './incidentsApi';
import { listProcessDefinitions, listTasks, serviceNameFor } from './tasksApi';
import { listReviewCases, type CaseSummary } from './caseHistoryApi';
import type { Contact } from './personsApi';

/** A case of the worklist, with its open task and incidents from the engine. */
export interface WorklistRow {
  processInstanceId: string;
  processDefinitionId: string;
  processDefinitionKey: string;
  serviceName: string;
  /** The case number, like `ER000001`; null for a service without the `caseNumber` feature. */
  businessKey: string | null;
  /** From the case data; empty when it has none. */
  applicantName: string;
  /** A username, or `person:<id>` until an assisted person has an account. */
  startUserId: string | null;
  startTime: string;
  endTime: string | null;
  /** See {@link statusFor}. */
  status: 'pending' | 'corrections' | 'incident' | 'confirmed' | 'rejected';
  currentTask: {
    id: string;
    name: string;
    taskDefinitionKey: string;
    assignee: string | null;
  } | null;
  /** What the case waits for when it has no open task. */
  waitingOn: { activityId: string; name: string } | null;
  incidents: Incident[];
  /** Started, but the first form was never submitted. A case sent back to that form is no draft. */
  isDraft: boolean;
  /** Waits for the fee, so the back office has nothing to do. */
  awaitingPayment: boolean;
  /** The civil servant who started it for the person, or null. */
  assistedBy: string | null;
  /** As they were at the start; null for a self-started case. */
  ownerContacts: Contact[] | null;
}

/** `Task_WaitForPayment` in both services. */
const PAYMENT_WAIT_ID = /wait\w*payment/i;

/**
 * An ended case is rejected only when its end event says so. Any other end, like the vehicle
 * service's `EndEvent_ReminderSent`, counts as confirmed.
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
 * The cases come from the backend's case list; their open tasks and incidents are added from the
 * engine.
 */
export async function listWorklist(): Promise<WorklistRow[]> {
  const [defs, cases, incidents, tasks] = await Promise.all([
    listProcessDefinitions(),
    listReviewCases(),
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

  return cases.map((c): WorklistRow => {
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
