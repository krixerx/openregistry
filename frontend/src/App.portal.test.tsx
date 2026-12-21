// @vitest-environment happy-dom

import { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { MemoryRouter } from 'react-router';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import './i18n';

let roles = {
  authenticated: true,
  isApplicant: true,
  isCivilServant: false,
  canViewStatistics: false,
};
vi.mock('./auth/AuthProvider', () => ({
  useAuth: () => ({
    ...roles,
    username: 'someone',
    displayName: 'Someone',
    canAdminister: false,
    login: () => {},
    register: () => {},
    logout: () => {},
  }),
}));
vi.mock('./pages/ServicesPage', () => ({ default: () => <p>services-page</p> }));
vi.mock('./pages/TasksPage', () => ({ default: () => <p>tasks-page</p> }));
vi.mock('./pages/StatisticsPage', () => ({ default: () => <p>statistics-page</p> }));
let portal = 'citizen';
vi.mock('./portal', () => ({
  get BACKOFFICE() {
    return portal === 'backoffice';
  },
}));
vi.mock('./api/caseHistoryApi', () => ({ countMyCases: () => Promise.resolve(0) }));

const { default: App } = await import('./App');

describe('App portal split', () => {
  let container: HTMLDivElement;
  let root: Root;

  beforeEach(() => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    container = document.createElement('div');
    document.body.appendChild(container);
    root = createRoot(container);
  });

  afterEach(() => {
    act(() => root.unmount());
    container.remove();
  });

  const render = async (which: string, path = '/') => {
    portal = which;
    await act(async () => {
      root.render(
        <MemoryRouter initialEntries={[path]}>
          <App />
        </MemoryRouter>,
      );
    });
  };

  it('serves a civil servant who is also an applicant as an applicant in the citizen portal', async () => {
    roles = {
      authenticated: true,
      isApplicant: true,
      isCivilServant: true,
      canViewStatistics: true,
    };
    await render('citizen');
    expect(container.textContent).toContain('services-page');
    expect(container.querySelector('a[href="/my-processes"]')).not.toBeNull();
    expect(container.querySelector('a[href="/persons"]')).toBeNull();
    expect(container.querySelector('a[href="/statistics"]')).toBeNull();
  });

  it('tells an account that is no applicant to use a citizen account', async () => {
    roles = {
      authenticated: true,
      isApplicant: false,
      isCivilServant: true,
      canViewStatistics: false,
    };
    await render('citizen');
    expect(container.querySelector('.form-error')?.textContent).toContain(
      'This account cannot apply for services.',
    );
    expect(container.textContent).not.toContain('services-page');
  });

  it('serves an applicant the services in the citizen portal', async () => {
    roles = {
      authenticated: true,
      isApplicant: true,
      isCivilServant: false,
      canViewStatistics: false,
    };
    await render('citizen');
    expect(container.textContent).toContain('services-page');
    expect(container.querySelector('a[href="/my-processes"]')).not.toBeNull();
  });

  it('keeps statistics out of the citizen portal', async () => {
    roles = {
      authenticated: true,
      isApplicant: true,
      isCivilServant: false,
      canViewStatistics: true,
    };
    await render('citizen', '/statistics');
    expect(container.textContent).not.toContain('statistics-page');
    expect(container.textContent).toContain('services-page');
  });

  it('tells an applicant in the back office to use the citizen portal', async () => {
    roles = {
      authenticated: true,
      isApplicant: true,
      isCivilServant: false,
      canViewStatistics: false,
    };
    await render('backoffice');
    expect(container.querySelector('.form-error')?.textContent).toContain(
      'no access to the back office',
    );
    expect(container.textContent).not.toContain('services-page');
  });

  it('serves a civil servant the tasks in the back office', async () => {
    roles = {
      authenticated: true,
      isApplicant: false,
      isCivilServant: true,
      canViewStatistics: false,
    };
    await render('backoffice');
    expect(container.textContent).toContain('tasks-page');
    expect(container.querySelector('.form-error')).toBeNull();
  });

  it('sends a statistics viewer without the civil-servant role to statistics', async () => {
    roles = {
      authenticated: true,
      isApplicant: false,
      isCivilServant: false,
      canViewStatistics: true,
    };
    await render('backoffice');
    expect(container.textContent).toContain('statistics-page');
  });

  it('asks an anonymous visitor of the back office to log in, without the services', async () => {
    roles = {
      authenticated: false,
      isApplicant: false,
      isCivilServant: false,
      canViewStatistics: false,
    };
    await render('backoffice');
    expect(container.textContent).toContain('Log in to work in the back office.');
    expect(container.textContent).not.toContain('services-page');
    expect(container.querySelector('.app-register')).toBeNull();
  });
});
