// @vitest-environment happy-dom
import { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import '../i18n';
import type { Notification } from '../api/notificationsApi';
import type { CaseHistory } from '../api/caseHistoryApi';

vi.mock('../auth/AuthProvider', () => ({ useAuth: () => ({ username: 'bart' }) }));
const markRead = vi.fn(async () => {});
vi.mock('../notifications/NotificationsProvider', () => ({
  useNotifications: () => ({ markRead }),
  useCaseChanges: () => {},
}));
vi.mock('../api/notificationsApi', () => ({ listNotifications: vi.fn() }));
vi.mock('../api/caseHistoryApi', () => ({ getCaseHistory: vi.fn() }));
vi.mock('../api/paymentLinkApi', () => ({ getPaymentLink: vi.fn(async () => '/pay/abc') }));
vi.mock('../api/tasksApi', () => ({
  listProcessDefinitions: vi.fn(async () => [
    { id: 'd', key: 'vehicleRegistration', name: 'Vehicle Registration' },
  ]),
  listTasksByInstance: vi.fn(async () => [{ id: 't1', processInstanceId: 'p', assignee: 'bart' }]),
}));

const { listNotifications } = await import('../api/notificationsApi');
const { getCaseHistory } = await import('../api/caseHistoryApi');
const { default: NotificationsPage } = await import('./NotificationsPage');

const note = (id: string, kind: string, read = false): Notification => ({
  id,
  kind,
  processInstanceId: 'p',
  caseNumber: 'VR-1',
  serviceKey: 'vehicleRegistration',
  createdAt: '2026-12-23T18:00:00Z',
  read,
});

const history = (openStep: object | null) =>
  ({
    processInstanceId: 'p',
    status: openStep ? 'running' : 'completed',
    openStep,
  }) as CaseHistory;

function Path() {
  return <p data-testid="path">{useLocation().pathname}</p>;
}

describe('NotificationsPage', () => {
  let container: HTMLDivElement;
  let root: Root;

  beforeEach(() => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    markRead.mockClear();
    container = document.createElement('div');
    document.body.appendChild(container);
    root = createRoot(container);
  });

  afterEach(async () => {
    await act(async () => root.unmount());
    container.remove();
  });

  async function render(items: Notification[], total = items.length) {
    vi.mocked(listNotifications).mockResolvedValue({
      items,
      total,
      unread: 9,
      page: 0,
      size: 20,
    });
    await act(async () => {
      root.render(
        <MemoryRouter initialEntries={['/notifications']}>
          <Routes>
            <Route path="/notifications" element={<NotificationsPage />} />
            <Route path="*" element={<Path />} />
          </Routes>
        </MemoryRouter>,
      );
    });
  }

  async function follow() {
    await act(async () => {
      container.querySelector<HTMLAnchorElement>('a.notification')!.click();
    });
  }

  const path = () => container.querySelector('[data-testid="path"]')?.textContent;
  const userStep = { kind: 'user', assignee: 'bart', taskKey: 'Task_SubmitDetails' };
  const payStep = { kind: 'wait', assignee: null, taskKey: 'Task_WaitForPayment' };

  it.each([
    ['certificate_issued', null, '/processes/p'],
    ['certificate_withdrawn', null, '/processes/p'],
    ['sent_back', userStep, '/tasks/t1'],
    ['sent_back', null, '/processes/p'],
    ['payment_due', payStep, '/pay/abc'],
    ['unheard_of', null, '/processes/p'],
  ])('leads a %s entry to %s -> %s', async (kind, step, expected) => {
    vi.mocked(getCaseHistory).mockResolvedValue(history(step));
    await render([note('n1', kind)]);
    await follow();
    expect(path()).toBe(expected);
    expect(markRead).toHaveBeenCalledWith(['n1']);
  });

  it('marks all of the unread entries it shows, and no other', async () => {
    await render([note('a', 'sent_back'), note('b', 'payment_due', true), note('c', 'x')]);
    await act(async () => {
      container.querySelector<HTMLButtonElement>('.mp-head button')!.click();
    });
    expect(markRead).toHaveBeenCalledWith(['a', 'c']);
    expect(container.querySelector('.notification.unread')).toBeNull();
  });

  it('says when there is nothing', async () => {
    await render([]);
    expect(container.textContent).toContain('You have no notifications.');
  });

  it('keeps the pager when a page fails to load', async () => {
    vi.spyOn(console, 'warn').mockImplementation(() => {});
    await render([note('n1', 'sent_back')], 45);
    const buttons = () =>
      container.querySelectorAll<HTMLButtonElement>('.notification-pages button');
    vi.mocked(listNotifications).mockRejectedValue(new Error('down'));
    await act(async () => buttons()[1].click());
    expect(container.querySelector('.form-error')).not.toBeNull();
    expect(buttons()[0].disabled).toBe(false);
  });

  it('says in its own words that the list could not be loaded', async () => {
    vi.spyOn(console, 'warn').mockImplementation(() => {});
    vi.mocked(listNotifications).mockRejectedValue(new Error('secret'));
    await act(async () => {
      root.render(
        <MemoryRouter>
          <NotificationsPage />
        </MemoryRouter>,
      );
    });
    expect(container.querySelector('.form-error')!.textContent).toContain(
      'Could not load your notifications',
    );
    expect(container.textContent).not.toContain('secret');
  });
});
