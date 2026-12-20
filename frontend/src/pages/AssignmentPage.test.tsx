// @vitest-environment happy-dom

import { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import '../i18n';
import { ApiError } from '../api/apiError';
import type { AssignmentOverview } from '../api/assignmentApi';

const overview: AssignmentOverview = {
  reviewerGroup: 'civil-servant',
  windowDays: 30,
  defaultMaxOpen: 10,
  services: [
    { key: 'vehicleRegistration', name: 'Vehicle Registration', automatic: false },
    { key: 'businessRegistration', name: null, automatic: true },
  ],
  reviewers: [
    {
      username: 'homer',
      available: true,
      maxOpen: 5,
      openTasks: 2,
      completedInWindow: 7,
      configured: true,
    },
  ],
  recent: [
    {
      stepId: 's1',
      processInstanceId: 'pi-1',
      caseNumber: 'VR-100',
      serviceKey: 'vehicleRegistration',
      taskName: 'Review',
      assignee: 'homer',
      reason: 'homer: 2 open, fastest',
      decidedAt: '2026-12-01T10:00:00Z',
    },
    {
      stepId: 's2',
      processInstanceId: 'pi-2',
      caseNumber: null,
      serviceKey: null,
      taskName: null,
      assignee: null,
      reason: 'nobody available',
      decidedAt: '2026-12-01T11:00:00Z',
    },
  ],
};

const fetchAssignment = vi.fn(async () => overview);
const setServiceAutomatic = vi.fn<(key: string, automatic: boolean) => Promise<void>>();
const saveReviewer =
  vi.fn<(username: string, settings: { available: boolean; maxOpen: number }) => Promise<void>>();
vi.mock('../api/assignmentApi', () => ({
  fetchAssignment: () => fetchAssignment(),
  setServiceAutomatic: (k: string, a: boolean) => setServiceAutomatic(k, a),
  saveReviewer: (u: string, s: { available: boolean; maxOpen: number }) => saveReviewer(u, s),
}));

const { default: AssignmentPage } = await import('./AssignmentPage');

describe('AssignmentPage', () => {
  let container: HTMLDivElement;
  let root: Root;

  beforeEach(async () => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    vi.clearAllMocks();
    setServiceAutomatic.mockResolvedValue();
    saveReviewer.mockResolvedValue();
    vi.spyOn(console, 'warn').mockImplementation(() => {});
    container = document.createElement('div');
    document.body.appendChild(container);
    root = createRoot(container);
    await act(async () => {
      root.render(<AssignmentPage />);
    });
  });

  afterEach(() => {
    act(() => root.unmount());
    container.remove();
  });

  const byLabel = (label: string) =>
    container.querySelector<HTMLInputElement>(`input[aria-label="${label}"]`)!;

  it('renders services, reviewers and decisions from the response', () => {
    const text = container.textContent ?? '';
    expect(text).toContain('Vehicle Registration');
    expect(text).toContain('businessRegistration');
    expect(text).toContain('Done in the last 30 days');
    expect(text).toContain('group civil-servant');
    expect(byLabel('Maximum open tasks of homer').value).toBe('5');
    expect(byLabel('homer is available').checked).toBe(true);
    expect(text).toContain('VR-100');
    expect(text).toContain('pi-2');
    expect(text).toContain('Left with the group');
    expect(text).toContain('homer: 2 open, fastest');
  });

  it('sends the service switch as a PUT call', async () => {
    await act(async () => {
      byLabel('Automatic assignment for Vehicle Registration').click();
    });
    expect(setServiceAutomatic).toHaveBeenCalledWith('vehicleRegistration', true);
    expect(fetchAssignment).toHaveBeenCalledTimes(2);
  });

  it('saves a changed maximum on blur and the availability switch', async () => {
    const max = byLabel('Maximum open tasks of homer');
    await act(async () => {
      max.focus();
      max.value = '8';
      max.dispatchEvent(new Event('input', { bubbles: true }));
      max.blur();
    });
    expect(saveReviewer).toHaveBeenCalledWith('homer', { available: true, maxOpen: 8 });

    await act(async () => {
      byLabel('homer is available').click();
    });
    expect(saveReviewer).toHaveBeenCalledWith('homer', { available: false, maxOpen: 5 });
  });

  it('adds a reviewer with the default maximum', async () => {
    const input = container.querySelector<HTMLInputElement>('input[aria-label="Username"]')!;
    const setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!;
    await act(async () => {
      setter.call(input, 'marge');
      input.dispatchEvent(new Event('input', { bubbles: true }));
    });
    await act(async () => {
      container.querySelector<HTMLButtonElement>('.assignment-add button')!.click();
    });
    expect(saveReviewer).toHaveBeenCalledWith('marge', { available: true, maxOpen: 10 });
  });

  it('shows the error as text when a save fails', async () => {
    setServiceAutomatic.mockRejectedValueOnce(
      new ApiError({ httpStatus: 400, backendCode: null, serverMessage: 'bad body' }),
    );
    await act(async () => {
      byLabel('Automatic assignment for Vehicle Registration').click();
    });
    const err = container.querySelector('.form-error');
    expect(err?.textContent).toContain('Could not save the assignment setting');
    expect(err?.textContent).not.toContain('bad body');
  });
});
