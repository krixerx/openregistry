import { beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('../auth/keycloak', () => ({
  keycloak: { authenticated: false },
  ensureFreshToken: vi.fn(),
}));

import type { CaseStep, CaseSummary } from './caseHistoryApi';
import { listWorklist, statusFor } from './worklist';

function step(overrides: Partial<CaseStep> = {}): CaseStep {
  return {
    stepId: 's-1',
    position: 0,
    kind: 'user',
    taskKey: 'Task_SubmitDetails',
    name: 'Submit details',
    formRef: 'owner-vehicle',
    status: 'open',
    assignee: 'lisa',
    candidateGroup: null,
    createdAt: '2026-06-01T10:00:00.000Z',
    assignedAt: null,
    endedAt: null,
    outcome: null,
    ...overrides,
  };
}

function running(overrides: Partial<CaseSummary> = {}): CaseSummary {
  return {
    processInstanceId: 'pi-1',
    caseNumber: null,
    serviceKey: 'vehicleRegistration',
    processDefinitionId: 'def-1',
    startedBy: 'lisa',
    status: 'running',
    outcome: null,
    startedAt: '2026-06-01T10:00:00.000Z',
    endedAt: null,
    openStep: step(),
    stepsDone: 0,
    sendBackReason: null,
    applicantName: null,
    assistedBy: null,
    ownerContacts: null,
    ...overrides,
  };
}

function ended(overrides: Partial<CaseSummary> = {}): CaseSummary {
  return running({
    status: 'completed',
    endedAt: '2026-06-01T10:30:00.000Z',
    openStep: null,
    ...overrides,
  });
}

describe('statusFor', () => {
  it('is pending for a running case', () => {
    expect(statusFor(running(), false)).toBe('pending');
  });

  it('is incident for a running case with an open incident', () => {
    expect(statusFor(running(), true)).toBe('incident');
  });

  it('is confirmed for a case ended at an approval end', () => {
    expect(statusFor(ended({ outcome: 'EndEvent_Approved' }), false)).toBe('confirmed');
  });

  it('is rejected for an end event whose id mentions Reject, in any case', () => {
    expect(statusFor(ended({ outcome: 'EndEvent_Rejected' }), false)).toBe('rejected');
    expect(statusFor(ended({ outcome: 'end_application_rejected' }), false)).toBe('rejected');
  });

  it('is confirmed for the reminder branch end, which is not a rejection', () => {
    expect(statusFor(ended({ outcome: 'EndEvent_ReminderSent' }), false)).toBe('confirmed');
  });

  it('is confirmed when an ended case has no outcome', () => {
    expect(statusFor(ended({ outcome: null }), false)).toBe('confirmed');
  });

  it('is confirmed for an ended case with a leftover incident', () => {
    expect(statusFor(ended({ outcome: 'EndEvent_Approved' }), true)).toBe('confirmed');
  });

  it('is corrections when the starter holds the open step with a send-back reason', () => {
    expect(statusFor(running({ sendBackReason: 'Fix the VIN' }), false)).toBe('corrections');
  });

  it('is pending when the open step is the back office, even with an old reason', () => {
    const c = running({ sendBackReason: 'Fix the VIN', openStep: step({ assignee: 'homer' }) });
    expect(statusFor(c, false)).toBe('pending');
  });

  it('stays incident when sent back and stuck', () => {
    expect(statusFor(running({ sendBackReason: 'Fix the VIN' }), true)).toBe('incident');
  });
});

describe('statusFor an assisted case', () => {
  it('is corrections when the owner holds the sent-back step', () => {
    const c = running({
      startedBy: 'person:p-1',
      assistedBy: 'homer',
      sendBackReason: 'Photo is unreadable',
      openStep: step({ assignee: 'person:p-1' }),
    });
    expect(statusFor(c, false)).toBe('corrections');
  });
});

describe('listWorklist', () => {
  const fetchMock = vi.fn();

  const definitions = [
    { id: 'def-1', key: 'vehicleRegistration', name: 'Vehicle registration', version: 3 },
  ];

  const cases: CaseSummary[] = [
    running({
      processInstanceId: 'pi-active-task',
      caseNumber: 'VR-1',
      applicantName: 'Ants Avaldaja',
      openStep: step({
        stepId: 'rec-1',
        position: 2,
        taskKey: 'Task_Review',
        name: 'Review application',
        assignee: null,
        candidateGroup: 'civil-servant',
      }),
    }),
    ended({
      processInstanceId: 'pi-ended',
      startedBy: 'bart',
      applicantName: 'Lisa',
      outcome: 'EndEvent_Approved',
    }),
    running({
      processInstanceId: 'pi-waiting',
      processDefinitionId: 'def-gone',
      serviceKey: 'businessRegistration',
      startedBy: 'maggie',
      applicantName: 'Kask',
      openStep: step({
        position: 3,
        kind: 'wait',
        taskKey: 'Wait_FounderSignatures',
        name: 'Wait for co-founder signatures',
        formRef: null,
        assignee: null,
      }),
    }),
    running({ processInstanceId: 'pi-draft', startedBy: 'lisa' }),
  ];

  const tasks = [
    {
      id: 't-1',
      name: 'Review application',
      created: '2026-06-10T08:05:00.000+0000',
      processInstanceId: 'pi-active-task',
      processDefinitionId: 'def-1',
      taskDefinitionKey: 'Task_Review',
      camundaFormRef: null,
      assignee: null,
    },
    {
      id: 't-draft',
      name: 'Submit details',
      created: '2026-06-10T08:00:00.000+0000',
      processInstanceId: 'pi-draft',
      processDefinitionId: 'def-1',
      taskDefinitionKey: 'Task_SubmitDetails',
      camundaFormRef: null,
      assignee: 'lisa',
    },
  ];

  const incidents = [
    {
      id: 'inc-1',
      processDefinitionId: 'def-1',
      processInstanceId: 'pi-ended',
      incidentTimestamp: '2026-06-09T08:30:00.000+0000',
      incidentType: 'failedJob',
      activityId: 'Task_SendEmail',
      incidentMessage: 'SMTP down',
      retryable: true,
    },
  ];

  function ok(payload: unknown) {
    return {
      ok: true,
      status: 200,
      statusText: 'OK',
      text: async () => JSON.stringify(payload),
      json: async () => payload,
    };
  }

  function answer(waitKey = 'Wait_FounderSignatures') {
    fetchMock.mockImplementation(async (url: string) => {
      if (url.startsWith('/api/public/services')) return ok(definitions);
      if (url.startsWith('/api/backoffice/incidents')) return ok(incidents);
      if (url.startsWith('/api/tasks')) return ok(tasks);
      if (url.startsWith('/api/review/cases')) {
        const items = cases.map((c) =>
          c.processInstanceId === 'pi-waiting' && c.openStep
            ? { ...c, openStep: { ...c.openStep, taskKey: waitKey } }
            : c,
        );
        return ok({ items, total: items.length, page: 0, size: 100 });
      }
      throw new Error(`Unrouted test URL: ${url}`);
    });
  }

  beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    answer();
  });

  it('joins the record with the runtime task, wait and incidents', async () => {
    const rows = await listWorklist();
    expect(rows.map((r) => r.processInstanceId)).toEqual([
      'pi-active-task',
      'pi-ended',
      'pi-waiting',
      'pi-draft',
    ]);
    const [active, endedRow, waiting] = rows;

    expect(active.serviceName).toBe('Vehicle registration');
    expect(active.businessKey).toBe('VR-1');
    expect(active.applicantName).toBe('Ants Avaldaja');
    expect(active.status).toBe('pending');
    expect(active.currentTask).toEqual({
      id: 't-1',
      name: 'Review application',
      taskDefinitionKey: 'Task_Review',
      assignee: null,
    });
    expect(active.waitingOn).toBeNull();

    expect(endedRow.status).toBe('confirmed');
    expect(endedRow.incidents).toHaveLength(1);
    expect(endedRow.currentTask).toBeNull();
    expect(endedRow.waitingOn).toBeNull();
    expect(endedRow.endTime).toBe('2026-06-01T10:30:00.000Z');

    expect(waiting.serviceName).toBe('businessRegistration');
    expect(waiting.status).toBe('pending');
    expect(waiting.currentTask).toBeNull();
    expect(waiting.waitingOn).toEqual({
      activityId: 'Wait_FounderSignatures',
      name: 'Wait for co-founder signatures',
    });
  });

  it('keeps a running case that newer ones pushed off the recent list', async () => {
    const old = (n: number) =>
      running({ processInstanceId: `pi-old-${n}`, startedAt: `2026-01-0${n}T10:00:00.000Z` });
    fetchMock.mockImplementation(async (url: string) => {
      if (!url.startsWith('/api/review/cases')) return ok([]);
      if (!url.includes('status=running')) {
        return ok({ items: [cases[0], cases[1]], total: 102, page: 0, size: 100 });
      }
      const page = Number(new URL(url, 'http://x').searchParams.get('page'));
      return ok({ items: [[cases[0], old(2)], [old(1)]][page] ?? [], total: 3, page, size: 2 });
    });
    const rows = await listWorklist();
    expect(rows.map((r) => r.processInstanceId)).toEqual([
      'pi-active-task',
      'pi-ended',
      'pi-old-2',
      'pi-old-1',
    ]);
  });

  it('marks a running case on its first step as a draft', async () => {
    const [active, endedRow, waiting, draft] = await listWorklist();
    expect(draft.isDraft).toBe(true);
    expect(active.isDraft).toBe(false);
    expect(endedRow.isDraft).toBe(false);
    expect(waiting.isDraft).toBe(false);
  });

  it('flags a case parked on the payment wait as awaiting payment', async () => {
    answer('Task_WaitForPayment');
    const rows = await listWorklist();
    expect(rows.filter((r) => r.awaitingPayment).map((r) => r.processInstanceId)).toEqual([
      'pi-waiting',
    ]);
  });

  it('does not flag a signature wait as awaiting payment', async () => {
    const rows = await listWorklist();
    expect(rows.some((r) => r.awaitingPayment)).toBe(false);
  });

  it('reads cases from the backend and never from engine history', async () => {
    await listWorklist();
    const urls = fetchMock.mock.calls.map((c) => c[0] as string);
    expect(urls.some((u) => u.startsWith('/api/review/cases?page=0&size=100'))).toBe(true);
    expect(urls.filter((u) => u.includes('/history/'))).toEqual([]);
  });

  it('gives a case that ended no current task even when the engine lists one', async () => {
    const rows = await listWorklist();
    expect(rows.find((r) => r.processInstanceId === 'pi-ended')?.currentTask).toBeNull();
  });
});
