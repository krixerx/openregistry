// @vitest-environment happy-dom

import { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('../auth/AuthProvider', () => ({ useAuth: () => ({ username: 'bart' }) }));
vi.mock('../components/DocumentsCard', () => ({ default: () => null }));
vi.mock('../components/ProcessTimeline', () => ({ default: () => null }));
vi.mock('../form-renderer/DeployedForm', async () => {
  const { useState } = await import('react');
  function DraftForm() {
    const [value, setValue] = useState('');
    return <input aria-label="draft" value={value} onChange={(e) => setValue(e.target.value)} />;
  }
  return { default: DraftForm };
});
vi.mock('../api/formsApi', () => ({ getTaskFormValues: vi.fn(), submitTask: vi.fn() }));
vi.mock('../api/camundaClient', () => ({
  getTask: vi.fn(),
  getDeployedForm: vi.fn(),
  getProcessDefinitionXml: vi.fn(),
  setTaskAssignee: vi.fn(),
}));

import i18n from '../i18n';
import { ApiError } from '../api/apiError';
import { getProcessDefinitionXml, getTask } from '../api/camundaClient';
import { getTaskFormValues } from '../api/formsApi';
import TaskDetailView from './TaskDetailView';

let root: Root;
let host: HTMLElement;
let warn: ReturnType<typeof vi.spyOn>;

async function mount() {
  await act(async () => {
    root.render(<TaskDetailView taskId="t1" onCompleted={() => {}} />);
  });
}

beforeEach(() => {
  host = document.createElement('div');
  document.body.appendChild(host);
  root = createRoot(host);
  warn = vi.spyOn(console, 'warn').mockImplementation(() => {});
  vi.mocked(getTask).mockReset();
  vi.mocked(getTaskFormValues).mockReset().mockResolvedValue({ values: {}, draft: false });
  vi.mocked(getProcessDefinitionXml).mockReset().mockRejectedValue(new Error('no xml'));
});

afterEach(async () => {
  await act(async () => root.unmount());
  warn.mockRestore();
  document.body.innerHTML = '';
  await i18n.changeLanguage('en');
  document.documentElement.lang = '';
  document.documentElement.dir = '';
});

describe('switching the language on an open task', () => {
  it('keeps what the applicant typed and does not load the task again', async () => {
    vi.mocked(getTask).mockResolvedValue({
      id: 't1',
      name: 'Review',
      processDefinitionId: 'svc:1:2',
      processInstanceId: 'p1',
      camundaFormRef: { key: 'draft-form', binding: 'deployment', version: null },
      assignee: 'bart',
    } as never);
    await mount();
    const input = host.querySelector('input') as HTMLInputElement;
    await act(async () => {
      const set = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!;
      set.call(input, 'typed text');
      input.dispatchEvent(new Event('input', { bubbles: true }));
    });
    expect((host.querySelector('input') as HTMLInputElement).value).toBe('typed text');

    await act(async () => {
      await i18n.changeLanguage('es');
    });

    expect(host.querySelector('input')).toBe(input);
    expect(input.value).toBe('typed text');
    expect(getTask).toHaveBeenCalledTimes(1);
  });

  it('shows an error that appeared before the switch in the new language', async () => {
    vi.mocked(getTask).mockRejectedValue(new ApiError({ httpStatus: 404, serverMessage: 'x' }));
    await mount();
    expect(host.textContent).toContain('Could not load the task');

    await act(async () => {
      await i18n.changeLanguage('es');
    });

    expect(host.textContent).toContain('No se pudo cargar la tarea');
    expect(host.textContent).not.toContain('Could not load');
    expect(getTask).toHaveBeenCalledTimes(1);
  });
});
