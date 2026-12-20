// @vitest-environment happy-dom

import { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { MemoryRouter, Route, Routes } from 'react-router';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('../auth/AuthProvider', () => ({
  useAuth: () => ({ authenticated: true, login: vi.fn() }),
}));
vi.mock('../pack/catalog', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../pack/catalog')>()),
  catalog: () => ({ services: {} }),
}));
vi.mock('../api/servicesApi', () => ({
  listServices: vi.fn(async () => [
    { id: 'd1', key: 'businessRegistration', name: 'Business registration', version: 1 },
  ]),
}));
vi.mock('../api/formsApi', () => ({ startCase: vi.fn() }));
vi.mock('../api/firstTask', () => ({ firstTaskId: vi.fn() }));

import '../i18n';
import { ApiError } from '../api/apiError';
import { firstTaskId } from '../api/firstTask';
import { startCase } from '../api/formsApi';
import ServicesPage from './ServicesPage';

let root: Root;
let host: HTMLDivElement;

async function open() {
  await act(async () => {
    root.render(
      <MemoryRouter initialEntries={['/']}>
        <Routes>
          <Route path="/" element={<ServicesPage />} />
          <Route path="/tasks/:id" element={<p>task page</p>} />
          <Route path="/my-processes" element={<p>my processes</p>} />
        </Routes>
      </MemoryRouter>,
    );
  });
  await act(async () => {});
  await act(async () => {
    (host.querySelector('button.btn') as HTMLButtonElement).click();
  });
}

beforeEach(() => {
  host = document.createElement('div');
  document.body.appendChild(host);
  root = createRoot(host);
  vi.spyOn(console, 'warn').mockImplementation(() => {});
  vi.mocked(startCase).mockReset();
  vi.mocked(firstTaskId).mockReset();
});

afterEach(async () => {
  await act(async () => root.unmount());
  host.remove();
  vi.restoreAllMocks();
});

describe('ServicesPage start', () => {
  it('starts through the forms API with no variables and opens the first task', async () => {
    vi.mocked(startCase).mockResolvedValue({ id: 'pi-1' });
    vi.mocked(firstTaskId).mockResolvedValue('task-9');
    await open();
    expect(startCase).toHaveBeenCalledWith('businessRegistration');
    expect(firstTaskId).toHaveBeenCalledWith('pi-1', expect.any(Function));
    expect(host.textContent).toContain('task page');
  });

  it('stops polling for the first task once the page is gone', async () => {
    vi.mocked(startCase).mockResolvedValue({ id: 'pi-1' });
    let cancelled: (() => boolean) | undefined;
    vi.mocked(firstTaskId).mockImplementation((_id, isCancelled) => {
      cancelled = isCancelled;
      return new Promise(() => {});
    });
    await open();
    expect(cancelled?.()).toBe(false);

    await act(async () => root.render(<p>elsewhere</p>));

    expect(cancelled?.()).toBe(true);
  });

  it('falls back to my processes when no task appears', async () => {
    vi.mocked(startCase).mockResolvedValue({ id: 'pi-1' });
    vi.mocked(firstTaskId).mockResolvedValue(null);
    await open();
    expect(host.textContent).toContain('my processes');
  });

  it('shows a failed start as text', async () => {
    vi.mocked(startCase).mockRejectedValue(
      new ApiError({ httpStatus: 503, backendCode: 'registry_unavailable', serverMessage: 'x' }),
    );
    await open();
    expect(host.querySelector('.form-error')?.textContent).toContain('registry is not available');
  });
});
