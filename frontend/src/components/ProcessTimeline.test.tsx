// @vitest-environment happy-dom
//
// Renders the case-progress timeline against canned case histories: a case
// sent back, one approved, one parked on the payment wait and one cancelled.

import { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { MemoryRouter } from 'react-router';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import '../i18n';
import type { CaseHistory, CaseStep } from '../api/caseHistoryApi';

const MODEL = {
  key: 'toy',
  name: 'Toy',
  steps: [
    {
      id: 'Task_Submit',
      name: 'Submit details',
      type: 'userTask',
      subProcess: null,
      defaultTarget: null,
    },
    {
      id: 'Task_Review',
      name: 'Review application',
      type: 'userTask',
      subProcess: null,
      defaultTarget: null,
    },
    {
      id: 'Task_WaitForPayment',
      name: 'Wait for state fee payment',
      type: 'receiveTask',
      subProcess: null,
      defaultTarget: null,
    },
    {
      id: 'EndEvent_Approved',
      name: 'Approved',
      type: 'endEvent',
      subProcess: null,
      defaultTarget: null,
    },
  ],
  flows: [
    { source: 'Task_Submit', target: 'Task_Review' },
    { source: 'Task_Review', target: 'Task_WaitForPayment' },
    { source: 'Task_WaitForPayment', target: 'EndEvent_Approved' },
  ],
};

const getCaseHistory = vi.fn<(id: string) => Promise<CaseHistory>>();
const getServiceModel = vi.fn(async () => MODEL);
const getPaymentLink = vi.fn(async () => '/pay/token');
const navigate = vi.fn();
let username = 'bart';

vi.mock('../api/caseHistoryApi', () => ({ getCaseHistory: (id: string) => getCaseHistory(id) }));
vi.mock('../api/tasksApi', () => ({ getServiceModel: () => getServiceModel() }));
vi.mock('../api/paymentLinkApi', () => ({ getPaymentLink: () => getPaymentLink() }));
vi.mock('../auth/AuthProvider', () => ({ useAuth: () => ({ username }) }));
vi.mock('react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('react-router')>()),
  useNavigate: () => navigate,
}));

const { default: ProcessTimeline } = await import('./ProcessTimeline');

function step(overrides: Partial<CaseStep>): CaseStep {
  return {
    stepId: 's',
    position: 0,
    kind: 'user',
    taskKey: 'Task_Submit',
    name: 'Submit details',
    formRef: null,
    status: 'completed',
    assignee: 'bart',
    candidateGroup: null,
    createdAt: '2026-10-01T09:00:00Z',
    assignedAt: null,
    endedAt: '2026-10-01T09:30:00Z',
    outcome: null,
    ...overrides,
  };
}

function history(overrides: Partial<CaseHistory>): CaseHistory {
  return {
    processInstanceId: 'pi-1',
    caseNumber: null,
    serviceKey: 'toy',
    processDefinitionId: 'toy:1:x',
    startedBy: 'bart',
    status: 'running',
    outcome: null,
    startedAt: '2026-10-01T09:00:00Z',
    endedAt: null,
    openStep: null,
    stepsDone: 0,
    sendBackReason: null,
    applicantName: null,
    assistedBy: null,
    ownerContacts: null,
    caseLanguage: 'en',
    data: {},
    steps: [],
    ...overrides,
  };
}

describe('ProcessTimeline', () => {
  let container: HTMLDivElement;
  let root: Root;

  async function render(h: CaseHistory) {
    getCaseHistory.mockResolvedValue(h);
    await act(async () => {
      root.render(
        <MemoryRouter>
          <ProcessTimeline processInstanceId={h.processInstanceId} />
        </MemoryRouter>,
      );
    });
  }

  const labels = () =>
    [...container.querySelectorAll('.step-label')].map((n) =>
      n.textContent?.replace(/^[^:]*: /, ''),
    );

  beforeEach(() => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    getCaseHistory.mockReset();
    getServiceModel.mockClear();
    getPaymentLink.mockClear();
    navigate.mockClear();
    username = 'bart';
    container = document.createElement('div');
    document.body.appendChild(container);
    root = createRoot(container);
  });

  afterEach(() => {
    act(() => root.unmount());
    container.remove();
  });

  it('shows a sent-back review with its chip, then the applicant step open again', async () => {
    const review = step({
      stepId: 'r1',
      position: 1,
      kind: 'user',
      taskKey: 'Task_Review',
      name: 'Review application',
      assignee: 'homer',
      outcome: 'sendback',
    });
    const open = step({
      stepId: 's2',
      position: 2,
      status: 'open',
      endedAt: null,
      createdAt: '2026-10-02T09:00:00Z',
    });
    await render(
      history({
        sendBackReason: 'Fix the VIN',
        openStep: open,
        steps: [step({ stepId: 's1' }), review, open],
      }),
    );

    const items = [...container.querySelectorAll('.step')];
    expect(items.map((i) => i.className)).toEqual([
      'step done',
      'step done',
      'step active',
      'step upcoming',
      'step upcoming',
    ]);
    expect(items[1].textContent).toContain('homer');
    expect(items[1].querySelector('.tl-chip.sentback')?.textContent).toBe('Sent back');
    expect(items[2].querySelector('.tl-chip.waiting')).not.toBeNull();
    expect(container.querySelector('.pay-alert')).toBeNull();
  });

  it('shows no name for a step owned by an unlinked person id', async () => {
    await render(
      history({
        status: 'completed',
        outcome: 'EndEvent_Approved',
        endedAt: '2026-10-03T09:00:00Z',
        steps: [step({ stepId: 's1', assignee: 'person:x' })],
      }),
    );
    expect(container.textContent).not.toContain('person:x');
  });

  it('names the civil servant who completed a step for its owner', async () => {
    await render(
      history({
        status: 'completed',
        outcome: 'EndEvent_Approved',
        endedAt: '2026-10-03T09:00:00Z',
        steps: [step({ stepId: 's1', assignee: 'person:x', completedBy: 'homer' })],
      }),
    );
    expect(container.textContent).toContain('homer');
    expect(container.textContent).not.toContain('person:x');
  });

  it('shows an approved review and no upcoming steps for an ended case', async () => {
    await render(
      history({
        status: 'completed',
        outcome: 'EndEvent_Approved',
        endedAt: '2026-10-03T09:00:00Z',
        steps: [
          step({ stepId: 's1' }),
          step({
            stepId: 'r1',
            position: 1,
            taskKey: 'Task_Review',
            name: 'Review application',
            assignee: 'homer',
            outcome: 'approve',
          }),
        ],
      }),
    );

    expect(labels()).toEqual(['Submit details', 'Review application']);
    expect(container.querySelector('.tl-chip.approved')?.textContent).toBe('Approved');
    expect(container.querySelector('.step.active, .step.upcoming')).toBeNull();
    expect(getServiceModel).not.toHaveBeenCalled();
  });

  it('offers the pay call to action on the payment wait and opens the pay link', async () => {
    const wait = step({
      stepId: 'w1',
      position: 2,
      kind: 'wait',
      taskKey: 'Task_WaitForPayment',
      name: 'Wait for state fee payment',
      status: 'open',
      assignee: null,
      endedAt: null,
    });
    await render(history({ openStep: wait, steps: [step({}), wait] }));

    expect(container.querySelector('.pay-alert')).not.toBeNull();
    expect(labels()).toContain('Wait for state fee payment');
    await act(async () => container.querySelector<HTMLButtonElement>('.pay-alert-btn')!.click());
    expect(getPaymentLink).toHaveBeenCalledTimes(1);
    expect(navigate).toHaveBeenCalledWith('/pay/token');
  });

  it('offers no pay call to action to someone who did not start the case', async () => {
    username = 'homer';
    const wait = step({
      stepId: 'w1',
      position: 2,
      kind: 'wait',
      taskKey: 'Task_WaitForPayment',
      name: 'Wait for state fee payment',
      status: 'open',
      assignee: null,
      endedAt: null,
    });
    await render(history({ openStep: wait, steps: [step({}), wait] }));

    expect(labels()).toContain('Wait for state fee payment');
    expect(container.querySelector('.pay-alert')).toBeNull();
  });

  it('shows the steps of a cancelled case as skipped, with nothing upcoming', async () => {
    await render(
      history({
        status: 'cancelled',
        endedAt: '2026-10-03T09:00:00Z',
        steps: [
          step({ stepId: 's1' }),
          step({
            stepId: 'r1',
            position: 1,
            taskKey: 'Task_Review',
            name: 'Review application',
            status: 'cancelled',
            assignee: null,
            endedAt: '2026-10-03T09:00:00Z',
          }),
        ],
      }),
    );

    const items = [...container.querySelectorAll('.step')];
    expect(items.map((i) => i.className)).toEqual(['step done', 'step canceled']);
    expect(items[1].textContent).toContain('Skipped');
    expect(container.querySelector('.pay-alert')).toBeNull();
    expect(getServiceModel).not.toHaveBeenCalled();
  });

  it('shows no engine history call and an error text when the record is unavailable', async () => {
    getCaseHistory.mockRejectedValue(new Error('boom'));
    await act(async () => {
      root.render(
        <MemoryRouter>
          <ProcessTimeline processInstanceId="pi-x" />
        </MemoryRouter>,
      );
    });
    expect(container.querySelector('.form-error')).not.toBeNull();
  });
});

it('keeps the steps on screen while it reads the case again, and when that fails', async () => {
  (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
  vi.spyOn(console, 'warn').mockImplementation(() => {});
  const host = document.createElement('div');
  const root = createRoot(host);
  const draw = (refreshKey: number) =>
    act(async () => {
      root.render(
        <MemoryRouter>
          <ProcessTimeline processInstanceId="p" refreshKey={refreshKey} />
        </MemoryRouter>,
      );
    });
  getCaseHistory.mockReset().mockResolvedValueOnce(history({ steps: [step({})] }));
  await draw(0);
  const list = host.querySelector('.stepper');

  getCaseHistory.mockRejectedValueOnce(new Error('down'));
  await draw(1);
  expect(host.querySelector('.stepper')).toBe(list);
  expect(host.querySelector('.form-error')).toBeNull();
  act(() => root.unmount());
});
