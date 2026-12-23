// @vitest-environment happy-dom
//
// Reproduces the stale case panel: after completing a task the case's next
// user task is created by an async continuation, so the first worklist
// refetch still shows the case without a task. The panel must keep the case
// open and follow the row once the next task exists, without a page reload.

import { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { MemoryRouter } from 'react-router';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import '../i18n';
import type { WorklistRow } from '../api/worklist';

function row(overrides: Partial<WorklistRow> = {}): WorklistRow {
  return {
    processInstanceId: 'a1b2c3d4-0000-4000-8000-000000000001',
    processDefinitionId: 'ePermits:1:x',
    processDefinitionKey: 'ePermits',
    serviceName: 'E-Permits',
    businessKey: 'ER000001',
    applicantName: 'Marta Quintero',
    startUserId: 'marta',
    startTime: '2026-11-20T10:00:00Z',
    endTime: null,
    status: 'pending',
    currentTask: null,
    waitingOn: null,
    incidents: [],
    isDraft: false,
    awaitingPayment: false,
    assistedBy: null,
    ownerContacts: null,
    ...overrides,
  };
}

const validation = { id: 'task-1', name: 'Validation', taskDefinitionKey: 'T1', assignee: null };
const followUp = {
  id: 'task-2',
  name: 'Additional review',
  taskDefinitionKey: 'T2',
  assignee: null,
};

const listWorklist = vi.fn<() => Promise<WorklistRow[]>>();

vi.mock('../api/incidentsApi', () => ({ retryIncident: vi.fn() }));
vi.mock('../api/worklist', () => ({ listWorklist: () => listWorklist() }));
vi.mock('../auth/AuthProvider', () => ({ useAuth: () => ({ username: 'homer' }) }));
vi.mock('./TaskDetailView', () => ({
  default: ({ taskId, onCompleted }: { taskId: string; onCompleted: () => void }) => (
    <div data-testid="task-panel">
      <span data-testid="task-id">{taskId}</span>
      <button type="button" data-testid="complete" onClick={onCompleted}>
        complete
      </button>
    </div>
  ),
}));
vi.mock('./ProcessHistoryView', () => ({
  default: () => <div data-testid="history-panel">completed form (read-only)</div>,
}));

const { default: TasksPage } = await import('./TasksPage');

const contacts = [
  {
    kind: 'email' as const,
    value: 'maria@example.org',
    relation: 'self' as const,
    name: null,
    primary: true,
  },
  {
    kind: 'phone' as const,
    value: '+3725550000',
    relation: 'relative' as const,
    name: 'Pedro',
    primary: true,
  },
];

describe('TasksPage case panel', () => {
  let container: HTMLDivElement;
  let root: Root;

  beforeEach(() => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    vi.useFakeTimers({ shouldAdvanceTime: true });
    container = document.createElement('div');
    document.body.appendChild(container);
    root = createRoot(container);
  });

  afterEach(() => {
    act(() => root.unmount());
    container.remove();
    vi.useRealTimers();
    listWorklist.mockReset();
  });

  const q = (id: string) => container.querySelector(`[data-testid="${id}"]`);

  it('opens a linked case that is not in the list', async () => {
    listWorklist.mockResolvedValue([row()]);
    await act(async () => {
      root.render(
        <MemoryRouter initialEntries={['/?case=an-older-closed-case']}>
          <TasksPage />
        </MemoryRouter>,
      );
    });
    expect(q('history-panel')).not.toBeNull();
  });

  it('shows the next task of the same case after completion', async () => {
    listWorklist
      .mockResolvedValueOnce([row({ currentTask: validation })])
      // Async gap: the completed task is gone, the next one not created yet.
      .mockResolvedValueOnce([row()])
      .mockResolvedValue([row({ currentTask: followUp })]);

    await act(async () => {
      root.render(
        <MemoryRouter initialEntries={[`/?case=${row().processInstanceId}`]}>
          <TasksPage />
        </MemoryRouter>,
      );
    });
    expect(q('task-id')?.textContent).toBe('task-1');
    expect(container.textContent).toContain('ER000001');

    await act(async () => {
      (q('complete') as HTMLButtonElement).click();
    });
    // First refetch: the case has no task yet (a single refetch, as before
    // the fix, would leave the panel on the read-only completed form).
    expect(listWorklist).toHaveBeenCalledTimes(2);

    await act(async () => {
      await vi.advanceTimersByTimeAsync(1000);
    });
    expect(q('history-panel')).toBeNull();
    expect(q('task-id')?.textContent).toBe('task-2');
    expect(listWorklist).toHaveBeenCalledTimes(3);
  });

  it('falls back to CASE- for a case without a business key', async () => {
    listWorklist.mockResolvedValue([row({ businessKey: null, currentTask: validation })]);
    await act(async () => {
      root.render(
        <MemoryRouter>
          <TasksPage />
        </MemoryRouter>,
      );
    });
    expect(container.textContent).toContain('CASE-a1b2c3d4');
  });

  it('shows a draft with the Draft status only, not also Pending', async () => {
    listWorklist.mockResolvedValue([
      row({ isDraft: true, businessKey: 'ER000009', processInstanceId: 'draft-1' }),
      row({ currentTask: validation }),
    ]);
    await act(async () => {
      root.render(
        <MemoryRouter>
          <TasksPage />
        </MemoryRouter>,
      );
    });
    const drafts = [...container.querySelectorAll('label')].find((l) =>
      /draft/i.test(l.textContent ?? ''),
    );
    await act(async () => {
      (drafts!.querySelector('input') as HTMLInputElement).click();
    });
    const rowOf = (key: string) =>
      [...container.querySelectorAll('li')].find((li) => li.textContent?.includes(key))!;
    expect(rowOf('ER000009').querySelector('.worklist-draft-tag')).not.toBeNull();
    expect(rowOf('ER000009').querySelector('.status-tag')).toBeNull();
    expect(rowOf('ER000001').querySelector('.status-tag')).not.toBeNull();
  });

  it('marks an assisted case in corrections and shows the snapshot contacts next to the open task', async () => {
    listWorklist.mockResolvedValue([
      row({
        status: 'corrections',
        currentTask: validation,
        applicantName: '',
        startUserId: 'person:0b1f',
        assistedBy: 'homer',
        ownerContacts: contacts,
      }),
    ]);
    await act(async () => {
      root.render(
        <MemoryRouter initialEntries={[`/?case=${row().processInstanceId}`]}>
          <TasksPage />
        </MemoryRouter>,
      );
    });
    expect(container.querySelector('.worklist-assisted-tag')?.textContent).toBe('Assisted');
    expect(container.querySelector('.assisted-contacts h2')?.textContent).toBe(
      'Contacts of (no name)',
    );
    expect(container.querySelector('.assisted-contacts')?.textContent).toContain(
      'maria@example.org',
    );
    expect(container.querySelector('.assisted-contacts')?.textContent).toContain('Pedro');
    expect(q('task-id')?.textContent).toBe('task-1');
    expect(container.textContent).not.toContain('person:0b1f');
  });

  it('shows a self-started case in corrections without a mark or contacts', async () => {
    listWorklist.mockResolvedValue([row({ status: 'corrections', currentTask: validation })]);
    await act(async () => {
      root.render(
        <MemoryRouter initialEntries={[`/?case=${row().processInstanceId}`]}>
          <TasksPage />
        </MemoryRouter>,
      );
    });
    expect(container.querySelector('.worklist-assisted-tag')).toBeNull();
    expect(container.querySelector('.assisted-contacts')).toBeNull();
    expect(q('task-id')?.textContent).toBe('task-1');
  });
});
