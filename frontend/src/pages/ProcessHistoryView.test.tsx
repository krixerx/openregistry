// @vitest-environment happy-dom

import { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('../components/CertificateCard', () => ({ default: () => <p>certificate-card</p> }));
let backoffice = false;
vi.mock('../portal', () => ({
  get BACKOFFICE() {
    return backoffice;
  },
}));
let civilServant = true;
vi.mock('../auth/AuthProvider', () => ({ useAuth: () => ({ isCivilServant: civilServant }) }));
vi.mock('../components/DocumentsCard', () => ({ default: () => null }));
vi.mock('../components/ProcessTimeline', () => ({ default: () => null }));
vi.mock('../form-renderer/DeployedForm', () => ({
  default: ({ data }: { data: Record<string, unknown> }) => (
    <pre data-testid="data">{JSON.stringify(data)}</pre>
  ),
}));
vi.mock('../api/bpmn', () => ({
  activityNames: () => new Map(),
}));
vi.mock('../api/tasksApi', () => ({ getServiceModel: vi.fn() }));
vi.mock('../api/caseHistoryApi', () => ({ getCaseHistory: vi.fn() }));
vi.mock('../api/formsApi', () => ({ getCaseFormValues: vi.fn() }));
vi.mock('../api/caseFormApi', () => ({ getLastForm: vi.fn() }));

import '../i18n';
import { getServiceModel } from '../api/tasksApi';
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
  backoffice = false;
  host = document.createElement('div');
  document.body.appendChild(host);
  root = createRoot(host);
  vi.spyOn(console, 'warn').mockImplementation(() => {});
  vi.mocked(getServiceModel).mockResolvedValue({
    key: 'x',
    name: 'Business registration',
    steps: [],
    flows: [],
  });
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

  it('reads the case again without blanking it, and keeps it when that fails', async () => {
    const history = (stepId: string) =>
      ({
        processInstanceId: 'p1',
        processDefinitionId: 'svc:1:2',
        serviceKey: 'svc',
        status: 'running',
        startedAt: '2026-01-01T00:00:00Z',
        endedAt: null,
        openStep: null,
        steps: [step({ stepId })],
      }) as never;
    const shown = () => host.querySelector('[data-testid="data"]')?.textContent;
    const again = (refreshKey: number) =>
      act(async () => {
        root.render(<ProcessHistoryView processInstanceId="p1" refreshKey={refreshKey} />);
      });
    vi.mocked(getCaseHistory).mockResolvedValue(history('s1'));
    vi.mocked(getCaseFormValues).mockResolvedValue({ company: 'Acme' });
    await again(0);

    let fail: (e: Error) => void = () => {};
    vi.mocked(getCaseHistory).mockImplementation(() => new Promise((_, reject) => (fail = reject)));
    await again(1);
    expect(shown()).toBe('{"company":"Acme"}');
    expect(host.textContent).not.toContain('Loading');
    await act(async () => fail(new Error('down')));
    expect(shown()).toBe('{"company":"Acme"}');
    expect(host.querySelector('.form-error')).toBeNull();

    vi.mocked(getCaseHistory).mockResolvedValue(history('s2'));
    vi.mocked(getCaseFormValues).mockResolvedValue({ company: 'Beta' });
    await again(2);
    expect(shown()).toBe('{"company":"Beta"}');
  });

  it.each([
    ['a civil servant on an ended case', true, true, 'completed', true],
    ['a civil servant on a running case', true, true, 'running', false],
    ['an administrator on an ended case', true, false, 'completed', false],
    ['an applicant on an ended case', false, false, 'completed', false],
  ])('shows the certificate card to %s', async (_who, staff, desk, status, shown) => {
    backoffice = staff;
    civilServant = desk;
    vi.mocked(getCaseHistory).mockResolvedValue({
      processInstanceId: 'p1',
      processDefinitionId: 'svc:1:2',
      serviceKey: 'svc',
      status,
      startedAt: '2026-01-01T00:00:00Z',
      endedAt: null,
      openStep: null,
      steps: [step({})],
    } as never);
    vi.mocked(getCaseFormValues).mockResolvedValue({});
    await mount();
    expect(host.textContent?.includes('certificate-card')).toBe(shown);
  });
});
