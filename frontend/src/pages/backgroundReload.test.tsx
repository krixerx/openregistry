// @vitest-environment happy-dom
import { act, type ReactNode } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { MemoryRouter, Route, Routes } from 'react-router';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import '../i18n';
import type { CaseChangeListener } from '../notifications/NotificationsProvider';

const listeners = new Set<CaseChangeListener>();
vi.mock('../notifications/NotificationsProvider', async () => {
  const { useEffect } = await import('react');
  return {
    useNotifications: () => ({ active: false, markRead: async () => {} }),
    useCaseChanges: (listener: CaseChangeListener) =>
      useEffect(() => {
        listeners.add(listener);
        return () => void listeners.delete(listener);
      }),
  };
});
vi.mock('../auth/AuthProvider', () => ({ useAuth: () => ({ username: 'bart' }) }));
vi.mock('../api/documentsApi', () => ({
  listMyDocuments: vi.fn(),
  listAttachments: vi.fn(),
  documentLabel: (_: unknown, c: string) => c,
  isGenerated: () => true,
  getDownloadUrl: vi.fn(),
}));
vi.mock('../api/tasksApi', () => ({ listProcessDefinitions: vi.fn(async () => []) }));
vi.mock('../api/caseHistoryApi', () => ({ listMyCases: vi.fn(async () => []) }));
const viewed = vi.fn();
vi.mock('./ProcessHistoryView', () => ({
  default: ({ refreshKey }: { refreshKey?: number }) => {
    viewed(refreshKey);
    return null;
  },
}));
vi.mock('../components/CaseDetailLayout', () => ({
  default: ({ children }: { children: ReactNode }) => <>{children}</>,
}));
const formViewed = vi.fn();
vi.mock('./TaskDetailView', () => ({
  default: () => {
    formViewed();
    return <input defaultValue="typed" />;
  },
}));

const { listMyDocuments, listAttachments } = await import('../api/documentsApi');
const { default: MyFilesPage } = await import('./MyFilesPage');
const { default: CompletedProcessPage } = await import('./CompletedProcessPage');
const { default: TaskDetailPage } = await import('./TaskDetailPage');
const { default: DocumentsCard } = await import('../components/DocumentsCard');

const doc = (filename: string) => ({
  id: filename,
  processInstanceId: 'p',
  category: 'generated-certificate',
  filename,
  contentType: 'application/pdf',
  createdAt: '2026-12-23T18:00:00Z',
  uploaderUserId: null,
});

describe('open pages update in the background', () => {
  let container: HTMLDivElement;
  let root: Root;

  beforeEach(() => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    vi.spyOn(console, 'warn').mockImplementation(() => {});
    container = document.createElement('div');
    document.body.appendChild(container);
    root = createRoot(container);
    viewed.mockClear();
    formViewed.mockClear();
  });

  afterEach(async () => {
    await act(async () => root.unmount());
    container.remove();
    listeners.clear();
    vi.restoreAllMocks();
  });

  async function render(element: ReactNode, path = '/', route = '*') {
    await act(async () => {
      root.render(
        <MemoryRouter initialEntries={[path]}>
          <Routes>
            <Route path={route} element={element} />
          </Routes>
        </MemoryRouter>,
      );
    });
  }

  const change = (ids: string[] | null) =>
    act(async () => listeners.forEach((l) => l(ids && new Set(ids))));

  it('keeps My files on screen while it reloads, and when the reload fails', async () => {
    let fail: (e: Error) => void = () => {};
    vi.mocked(listMyDocuments)
      .mockResolvedValueOnce([doc('first.pdf')])
      .mockImplementationOnce(() => new Promise((_, reject) => (fail = reject)))
      .mockResolvedValue([doc('first.pdf'), doc('second.pdf')]);
    await render(<MyFilesPage />);
    const row = container.querySelector('.mf-row');

    await change(['p']);
    expect(container.querySelector('.mf-row')).toBe(row);
    await act(async () => fail(new Error('down')));
    expect(container.querySelector('.mf-row')).toBe(row);
    expect(container.querySelector('.form-error')).toBeNull();

    await change(null);
    expect(container.querySelectorAll('.mf-row')).toHaveLength(2);
    expect(container.querySelector('.mf-row')).toBe(row);
  });

  it('keeps the documents card when reading it again fails', async () => {
    vi.mocked(listAttachments)
      .mockResolvedValueOnce([doc('first.pdf')])
      .mockRejectedValue(new Error('down'));
    await render(<DocumentsCard processInstanceId="p" refreshKey={0} />);
    await render(<DocumentsCard processInstanceId="p" refreshKey={1} />);
    expect(container.textContent).toContain('first.pdf');
    expect(container.querySelector('.form-error')).toBeNull();
  });

  it('reloads the case page for its own case only', async () => {
    await render(<CompletedProcessPage />, '/processes/p', '/processes/:processInstanceId');
    await change(['other']);
    expect(viewed).toHaveBeenLastCalledWith(0);
    await change(['other', 'p']);
    expect(viewed).toHaveBeenLastCalledWith(1);
    await change(null);
    expect(viewed).toHaveBeenLastCalledWith(2);
  });

  it('leaves an open form alone', async () => {
    await render(<TaskDetailPage />, '/tasks/t', '/tasks/:taskId');
    const renders = formViewed.mock.calls.length;
    await change(null);
    expect(listeners.size).toBe(0);
    expect(formViewed).toHaveBeenCalledTimes(renders);
  });
});
