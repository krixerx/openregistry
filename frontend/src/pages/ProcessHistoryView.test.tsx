// @vitest-environment happy-dom

import { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('../components/DocumentsCard', () => ({ default: () => null }));
vi.mock('../components/ProcessTimeline', () => ({ default: () => null }));
vi.mock('../form-renderer/DeployedForm', () => ({
  default: ({ data }: { data: Record<string, unknown> }) => (
    <pre data-testid="data">{JSON.stringify(data)}</pre>
  ),
}));
vi.mock('../api/bpmn', () => ({
  parseActivityNames: () => new Map(),
  parseProcessName: () => 'Business registration',
}));
vi.mock('../api/camundaClient', () => ({ getProcessDefinitionXml: vi.fn() }));
vi.mock('../api/caseHistoryApi', () => ({ getCaseHistory: vi.fn() }));
vi.mock('../api/formsApi', () => ({ getCaseFormValues: vi.fn() }));
vi.mock('../api/caseFormApi', () => ({ getLastForm: vi.fn() }));

import '../i18n';
import { getProcessDefinitionXml } from '../api/camundaClient';
import { getCaseHistory } from '../api/caseHistoryApi';
import { getCaseFormValues } from '../api/formsApi';
import ProcessHistoryView from './ProcessHistoryView';

let root: Root;
let host: HTMLDivElement;

const step = (over: object) => ({
  stepId: 's1',
  position: 1,
  kind: 'user',
  taskKey: 'k',
  name: 'Details',
  formRef: 'business-details',
  status: 'completed',
  assignee: 'bart',
  createdAt: '2026-01-01T00:00:00Z',
  endedAt: '2026-01-01T00:00:00Z',
  ...over,
});

beforeEach(() => {
  host = document.createElement('div');
  document.body.appendChild(host);
  root = createRoot(host);
  vi.spyOn(console, 'warn').mockImplementation(() => {});
  vi.mocked(getProcessDefinitionXml).mockResolvedValue({ id: 'x', bpmn20Xml: '<x/>' });
  vi.mocked(getCaseFormValues).mockReset();
});

afterEach(async () => {
  await act(async () => root.unmount());
  host.remove();
  vi.restoreAllMocks();
});

async function mount() {
  await act(async () => {
    root.render(<ProcessHistoryView processInstanceId="p1" />);
  });
}

describe('ProcessHistoryView', () => {
  it('renders the values the forms API returns for the last completed step, not the history data', async () => {
    vi.mocked(getCaseHistory).mockResolvedValue({
      processInstanceId: 'p1',
      processDefinitionId: 'svc:1:2',
      serviceKey: 'svc',
      status: 'running',
      startedAt: '2026-01-01T00:00:00Z',
      endedAt: null,
      openStep: null,
      data: { company: 'from history' },
      steps: [
        step({ stepId: 's1', position: 1, formRef: 'old' }),
        step({ stepId: 's2', position: 2 }),
      ],
    } as never);
    vi.mocked(getCaseFormValues).mockResolvedValue({ company: 'Acme' });
    await mount();
    expect(getCaseFormValues).toHaveBeenCalledWith('p1', 'business-details');
    expect(host.querySelector('[data-testid="data"]')?.textContent).toBe('{"company":"Acme"}');
  });

  it('shows a failed values read as text', async () => {
    vi.mocked(getCaseHistory).mockResolvedValue({
      processInstanceId: 'p1',
      processDefinitionId: 'svc:1:2',
      serviceKey: 'svc',
      status: 'running',
      startedAt: '2026-01-01T00:00:00Z',
      openStep: null,
      data: {},
      steps: [step({})],
    } as never);
    const { ApiError } = await import('../api/apiError');
    vi.mocked(getCaseFormValues).mockRejectedValue(
      new ApiError({ httpStatus: 404, backendCode: 'not_found', serverMessage: 'x' }),
    );
    await mount();
    expect(host.querySelector('.form-error')).not.toBeNull();
  });
});
