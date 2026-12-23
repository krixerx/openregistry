// @vitest-environment happy-dom
import { act, type ReactNode } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { MemoryRouter } from 'react-router';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import i18n from '../i18n';
import type { Notification } from '../api/notificationsApi';

let auth = { authenticated: true, isApplicant: true, username: 'bart' };
vi.mock('../auth/AuthProvider', () => ({ useAuth: () => auth }));
let backoffice = false;
vi.mock('../portal', () => ({
  get BACKOFFICE() {
    return backoffice;
  },
}));
vi.mock('../api/notificationsApi', () => ({
  MAX_BATCH: 200,
  listNotifications: vi.fn(),
  markNotificationsRead: vi.fn(),
}));
const stop = vi.fn();
vi.mock('./stream', () => ({ openChangeStream: vi.fn(() => stop) }));

const { listNotifications, markNotificationsRead } = await import('../api/notificationsApi');
const { keycloak } = await import('../auth/keycloak');
const { openChangeStream } = await import('./stream');
const { NotificationsProvider, useCaseChanges, COLLECT_MS } =
  await import('./NotificationsProvider');
const { default: NotificationBell } = await import('./NotificationBell');
const { default: CaseNews } = await import('./CaseNews');

const note: Notification = {
  id: 'n1',
  kind: 'certificate_issued',
  processInstanceId: 'p1',
  caseNumber: null,
  serviceKey: 'vehicleRegistration',
  createdAt: '2026-12-23T18:00:00Z',
  read: false,
};

describe('notifications', () => {
  let container: HTMLDivElement;
  let root: Root;
  let unread: number;
  let news: Notification[];

  beforeEach(() => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    vi.useFakeTimers();
    auth = { authenticated: true, isApplicant: true, username: 'bart' };
    backoffice = false;
    unread = 1;
    news = [];
    vi.mocked(listNotifications)
      .mockReset()
      .mockImplementation(async (q) => ({
        items: q?.processInstanceId ? news : [],
        total: 0,
        unread,
        page: 0,
        size: 20,
      }));
    vi.mocked(markNotificationsRead).mockReset().mockResolvedValue(0);
    vi.mocked(openChangeStream).mockClear();
    stop.mockClear();
    container = document.createElement('div');
    document.body.appendChild(container);
    root = createRoot(container);
  });

  afterEach(async () => {
    await act(async () => root.unmount());
    container.remove();
    vi.useRealTimers();
    keycloak.refreshTokenParsed = undefined;
    await i18n.changeLanguage('en');
  });

  async function render(children: ReactNode) {
    await act(async () => {
      root.render(
        <MemoryRouter>
          <NotificationsProvider>{children}</NotificationsProvider>
        </MemoryRouter>,
      );
    });
  }

  const stream = () => vi.mocked(openChangeStream).mock.calls[0][0];
  const link = () => container.querySelector<HTMLAnchorElement>('a[href="/notifications"]');

  it.each([
    ['the back office', true, true],
    ['an anonymous visitor', false, false],
  ])('opens no stream and sends nothing for %s', async (_, isBackoffice, authenticated) => {
    backoffice = isBackoffice;
    auth = { ...auth, authenticated };
    await render(
      <>
        <NotificationBell />
        <CaseNews processInstanceId="p1" />
      </>,
    );
    expect(openChangeStream).not.toHaveBeenCalled();
    expect(listNotifications).not.toHaveBeenCalled();
    expect(link()).toBeNull();
  });

  it('closes the stream on sign-out', async () => {
    await render(<NotificationBell />);
    auth = { ...auth, authenticated: false };
    await render(<NotificationBell />);
    expect(stop).toHaveBeenCalled();
  });

  it('collects changes, then reads the count and tells the pages once', async () => {
    const seen = vi.fn();
    function Page() {
      useCaseChanges(seen);
      return null;
    }
    await render(<Page />);
    vi.mocked(listNotifications).mockClear();
    act(() => {
      stream().onChanged('a');
      stream().onChanged('b');
    });
    expect(seen).not.toHaveBeenCalled();
    await act(() => vi.advanceTimersByTimeAsync(COLLECT_MS));
    expect(listNotifications).toHaveBeenCalledTimes(1);
    expect(seen.mock.calls).toEqual([[new Set(['a', 'b'])]]);

    act(() => stream().onOpen());
    await act(() => vi.advanceTimersByTimeAsync(COLLECT_MS));
    expect(seen.mock.calls[1]).toEqual([null]);
    expect(listNotifications).toHaveBeenCalledTimes(2);
  });

  it('reads nothing for a change that arrives after the session has ended', async () => {
    const seen = vi.fn();
    function Page() {
      useCaseChanges(seen);
      return null;
    }
    await render(<Page />);
    vi.mocked(listNotifications).mockClear();
    keycloak.refreshTokenParsed = { exp: Math.floor(Date.now() / 1000) - 1 };
    act(() => stream().onChanged('a'));
    await act(() => vi.advanceTimersByTimeAsync(COLLECT_MS));
    expect(listNotifications).not.toHaveBeenCalled();
    expect(seen).not.toHaveBeenCalled();
  });

  it('names the count in the link and announces a rise without moving the focus', async () => {
    await render(
      <>
        <button type="button">elsewhere</button>
        <NotificationBell />
      </>,
    );
    const status = () => container.querySelector('[role="status"]')!.textContent;
    expect(link()!.getAttribute('aria-label')).toBe('Notifications, 1 unread');
    expect(status()).toBe('');

    const button = container.querySelector('button')!;
    button.focus();
    unread = 2;
    act(() => stream().onChanged('a'));
    await act(() => vi.advanceTimersByTimeAsync(COLLECT_MS));
    expect(status()).toBe('Notifications, 2 unread');
    expect(document.activeElement).toBe(button);
  });

  it('has every Arabic plural form for the count', async () => {
    await i18n.changeLanguage('ar');
    const texts = [0, 1, 2, 3, 11, 100].map((count) =>
      i18n.t('notifications:bell.unread', { count }),
    );
    expect(new Set(texts).size).toBe(6);
    expect(texts.join()).not.toContain('bell.');
  });

  it('keeps the case lines after marking them read, and lowers the count', async () => {
    news = [note];
    await render(
      <>
        <NotificationBell />
        <CaseNews processInstanceId="p1" />
      </>,
    );
    expect(markNotificationsRead).toHaveBeenCalledWith(['n1']);
    expect(link()!.getAttribute('aria-label')).toBe('Notifications');

    news = [];
    unread = 0;
    act(() => stream().onChanged('p1'));
    await act(() => vi.advanceTimersByTimeAsync(COLLECT_MS));
    expect(container.querySelectorAll('.case-news li')).toHaveLength(1);

    news = [{ ...note, id: 'n2', kind: 'something_new' }];
    act(() => stream().onChanged('p1'));
    await act(() => vi.advanceTimersByTimeAsync(COLLECT_MS));
    expect(container.querySelector('.case-news li')!.textContent).toContain(
      'There is news about your case',
    );
    expect(container.querySelectorAll('.case-news li')).toHaveLength(2);
  });
});
