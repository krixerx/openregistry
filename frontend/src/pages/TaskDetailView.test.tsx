// @vitest-environment happy-dom

import { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('../auth/AuthProvider', () => ({ useAuth: () => ({ username: 'homer' }) }));
vi.mock('../components/DocumentsCard', () => ({ default: () => null }));
vi.mock('../components/ProcessTimeline', () => ({ default: () => null }));
vi.mock('../form-renderer/DeployedForm', () => ({
  default: ({
    data,
    onComplete,
  }: {
    data: Record<string, unknown>;
    onComplete: (v: unknown) => void;
  }) => (
    <div>
      <pre data-testid="data">{JSON.stringify(data)}</pre>
      <button
        type="button"
        onClick={() => onComplete({ decision: { value: 'approve', type: 'String' } })}
      >
        go
      </button>
    </div>
  ),
}));
vi.mock('../api/camundaClient', () => ({
  getTask: vi.fn(),
  getDeployedForm: vi.fn(),
  getProcessDefinitionXml: vi.fn(),
  setTaskAssignee: vi.fn(),
}));
vi.mock('../api/formsApi', () => ({ getTaskFormValues: vi.fn(), submitTask: vi.fn() }));

import '../i18n';
import { ApiError } from '../api/apiError';
import { getProcessDefinitionXml, getTask, setTaskAssignee } from '../api/camundaClient';
import { getTaskFormValues, submitTask } from '../api/formsApi';
import TaskDetailView from './TaskDetailView';

let root: Root;
let host: HTMLDivElement;
const onCompleted = vi.fn();

async function mount() {
  await act(async () => {
    root.render(<TaskDetailView taskId="t1" onCompleted={onCompleted} />);
  });
}

async function press() {
  await act(async () => {
    (host.querySelector('button') as HTMLButtonElement).click();
  });
}

beforeEach(() => {
  host = document.createElement('div');
  document.body.appendChild(host);
  root = createRoot(host);
  vi.spyOn(console, 'warn').mockImplementation(() => {});
  onCompleted.mockReset();
  vi.mocked(getTask)
    .mockReset()
    .mockResolvedValue({
      id: 't1',
      name: 'Review',
      processDefinitionId: 'svc:1:2',
      processInstanceId: 'p1',
      camundaFormRef: { key: 'f', binding: 'deployment', version: null },
      assignee: null,
    } as never);
  vi.mocked(getProcessDefinitionXml).mockReset().mockRejectedValue(new Error('no xml'));
  vi.mocked(getTaskFormValues)
    .mockReset()
    .mockResolvedValue({ values: { company: { name: 'Acme' } }, draft: true });
  vi.mocked(submitTask).mockReset().mockResolvedValue(undefined);
  vi.mocked(setTaskAssignee).mockReset().mockResolvedValue(undefined);
});

afterEach(async () => {
  await act(async () => root.unmount());
  host.remove();
  vi.restoreAllMocks();
});

describe('TaskDetailView', () => {
  it('renders the plain values of the forms API', async () => {
    await mount();
    expect(host.querySelector('[data-testid="data"]')?.textContent).toBe(
      '{"company":{"name":"Acme"}}',
    );
  });

  it('claims first, then submits through the forms API', async () => {
    const order: string[] = [];
    vi.mocked(setTaskAssignee).mockImplementation(async () => void order.push('claim'));
    vi.mocked(submitTask).mockImplementation(async () => void order.push('submit'));
    await mount();
    await press();
    expect(order).toEqual(['claim', 'submit']);
    expect(submitTask).toHaveBeenCalledWith('t1', {
      decision: { value: 'approve', type: 'String' },
    });
    expect(onCompleted).toHaveBeenCalledOnce();
  });

  it('shows a refused submit as text and does not complete', async () => {
    vi.mocked(submitTask).mockRejectedValue(
      new ApiError({ httpStatus: 400, backendCode: 'invalid_values', serverMessage: 'x' }),
    );
    await mount();
    await press();
    expect(host.querySelector('.form-error')?.textContent).toContain('not valid');
    expect(onCompleted).not.toHaveBeenCalled();
  });
});
