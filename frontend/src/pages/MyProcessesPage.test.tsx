// @vitest-environment happy-dom
//
// Renders "My cases" against canned backend case summaries: a sent-back case
// links to its runtime task, a payment wait asks for payment, and an approved
// case lands in the completed section.

import { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { MemoryRouter } from 'react-router';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import '../i18n';
import type { CaseStep, CaseSummary } from '../api/caseHistoryApi';

function step(overrides: Partial<CaseStep>): CaseStep {
  return {
    stepId: 's',
    position: 0,
    kind: 'user',
    taskKey: 'Task_SubmitDetails',
    name: 'Submit details',
    formRef: null,
    status: 'open',
    assignee: 'bart',
    candidateGroup: null,
    createdAt: '2026-10-01T09:00:00Z',
    assignedAt: null,
    endedAt: null,
    outcome: null,
    ...overrides,
  };
}

function summary(overrides: Partial<CaseSummary>): CaseSummary {
  return {
    processInstanceId: 'pi',
    caseNumber: null,
    serviceKey: 'vehicleRegistration',
    processDefinitionId: 'def-v',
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
    ...overrides,
  };
}

const cases: CaseSummary[] = [
  summary({
    processInstanceId: 'pi-sent-back',
    sendBackReason: 'Fix the VIN',
    openStep: step({ position: 2 }),
  }),
  summary({
    processInstanceId: 'pi-pay',
    openStep: step({
      kind: 'wait',
      taskKey: 'Task_WaitForPayment',
      name: 'Wait for state fee payment',
      assignee: null,
    }),
  }),
  summary({
    processInstanceId: 'pi-review',
    openStep: step({ taskKey: 'Task_Review', assignee: 'homer' }),
  }),
  summary({
    processInstanceId: 'pi-done',
    status: 'completed',
    outcome: 'EndEvent_Approved',
    endedAt: '2026-10-02T09:00:00Z',
  }),
  summary({
    processInstanceId: 'pi-cancelled',
    status: 'cancelled',
    endedAt: '2026-10-02T10:00:00Z',
  }),
];

vi.mock('../api/caseHistoryApi', () => ({ listMyCases: vi.fn(async () => cases) }));
vi.mock('../api/tasksApi', () => ({
  listProcessDefinitions: vi.fn(async () => [
    { id: 'def-v', key: 'vehicleRegistration', name: 'Vehicle Registration', version: 1 },
  ]),
  listTasks: vi.fn(async () => [
    { id: 't-9', processInstanceId: 'pi-sent-back', assignee: 'bart' },
    { id: 't-review', processInstanceId: 'pi-review', assignee: 'homer' },
  ]),
  serviceNameFor: () => 'Vehicle Registration',
}));
vi.mock('../api/draftCaseApi', () => ({
  listDraftCaseIds: vi.fn(async () => new Set<string>()),
  deleteDraftCase: vi.fn(),
}));
vi.mock('../api/paymentLinkApi', () => ({ getPaymentLink: vi.fn() }));
vi.mock('../auth/AuthProvider', () => ({ useAuth: () => ({ username: 'bart' }) }));

const { default: MyProcessesPage } = await import('./MyProcessesPage');

describe('MyProcessesPage', () => {
  let container: HTMLDivElement;
  let root: Root;

  beforeEach(async () => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    container = document.createElement('div');
    document.body.appendChild(container);
    root = createRoot(container);
    await act(async () => {
      root.render(
        <MemoryRouter>
          <MyProcessesPage />
        </MemoryRouter>,
      );
    });
  });

  afterEach(() => {
    act(() => root.unmount());
    container.remove();
  });

  const hrefs = (selector: string) =>
    [...container.querySelectorAll(selector)].map((a) => a.getAttribute('href'));

  it('puts the cases waiting on the applicant first, a sent-back one linking to its task', () => {
    expect(hrefs('.mp-action')).toEqual(['/tasks/t-9', '/processes/pi-pay']);
    expect(container.querySelector('.mp-action-reason')?.textContent).toContain('Fix the VIN');
  });

  it('lists the back-office case in progress and ended cases as completed', () => {
    expect(hrefs('.mp-section .mp-row')).toEqual(['/processes/pi-review']);
    expect(hrefs('.mp-completed .mp-row')).toEqual([
      '/processes/pi-cancelled',
      '/processes/pi-done',
    ]);
    expect(container.querySelector('.mp-completed .pill-ok')).not.toBeNull();
  });

  it('gives every case a rosette and seals only the approved one', () => {
    expect(container.querySelectorAll('.mp-action .rosette, .mp-row .rosette')).toHaveLength(5);
    const sealed = [...container.querySelectorAll('.rosette.sealed')];
    expect(sealed.map((r) => r.closest('a')?.getAttribute('href'))).toEqual(['/processes/pi-done']);
  });
});
