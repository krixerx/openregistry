// @vitest-environment happy-dom

import { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { MemoryRouter } from 'react-router';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import './i18n';

let canAdminister = false;
vi.mock('./auth/AuthProvider', () => ({
  useAuth: () => ({
    authenticated: true,
    username: 'homer',
    displayName: 'Homer',
    isCivilServant: true,
    isApplicant: false,
    canViewStatistics: false,
    canAdminister,
    login: () => {},
    register: () => {},
    logout: () => {},
  }),
}));
vi.mock('./pages/AssignmentPage', () => ({ default: () => <p>assignment-page</p> }));
vi.mock('./pages/TasksPage', () => ({ default: () => <p>tasks-page</p> }));

vi.mock('./portal', () => ({ BACKOFFICE: true }));
const { default: App } = await import('./App');

describe('App assignment gate', () => {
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

  const render = async () =>
    act(async () => {
      root.render(
        <MemoryRouter initialEntries={['/assignment']}>
          <App />
        </MemoryRouter>,
      );
    });

  it('shows the link and the page to an administrator', async () => {
    canAdminister = true;
    await render();
    expect(container.querySelector('a[href="/assignment"]')).not.toBeNull();
    expect(container.textContent).toContain('assignment-page');
  });

  it('hides the link and redirects everyone else', async () => {
    canAdminister = false;
    await render();
    expect(container.querySelector('a[href="/assignment"]')).toBeNull();
    expect(container.textContent).not.toContain('assignment-page');
    expect(container.textContent).toContain('tasks-page');
  });
});
