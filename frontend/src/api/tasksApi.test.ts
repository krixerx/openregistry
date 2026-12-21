import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

const auth = vi.hoisted(() => ({ authenticated: true }));

vi.mock('../auth/keycloak', () => ({
  keycloak: auth,
  ensureFreshToken: vi.fn(async () => 'tok-1'),
}));

import { keysOf } from './apiError';
import {
  getDeployedForm,
  getServiceModel,
  getTask,
  listTasks,
  listTasksByInstance,
  serviceNameFor,
  TasksApiError,
} from './tasksApi';

const fetchMock = vi.fn();

function answer(body: unknown, status = 200) {
  return {
    ok: status < 300,
    status,
    statusText: 'x',
    text: async () => JSON.stringify(body),
    json: async () => body,
  };
}

beforeEach(() => {
  vi.spyOn(console, 'warn').mockImplementation(() => undefined);
  fetchMock.mockReset();
  fetchMock.mockResolvedValue(answer([]));
  vi.stubGlobal('fetch', fetchMock);
});

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe('task calls', () => {
  it.each([
    ['listTasks', () => listTasks(), '/api/tasks'],
    [
      'listTasksByInstance',
      () => listTasksByInstance('pi 1'),
      '/api/tasks?processInstanceId=pi%201',
    ],
    ['getTask', () => getTask('t/1'), '/api/tasks/t%2F1'],
    ['getDeployedForm', () => getDeployedForm('t-1'), '/api/tasks/t-1/form'],
    [
      'getServiceModel',
      () => getServiceModel('vehicleRegistration'),
      '/api/services/vehicleRegistration/model',
    ],
  ])('%s calls the backend with the Bearer and no-store', async (_, run, url) => {
    await run();
    const [calledUrl, init] = fetchMock.mock.calls[0] as [string, RequestInit];
    expect(calledUrl).toBe(url);
    expect(init.cache).toBe('no-store');
    expect((init.headers as Record<string, string>).Authorization).toBe('Bearer tok-1');
  });

  it('keys a missing task by the backend code', async () => {
    fetchMock.mockResolvedValue(answer({ code: 'not_found', message: 'x' }, 404));
    const e = await getTask('t-1').catch((x: unknown) => x);
    expect(e).toBeInstanceOf(TasksApiError);
    expect(keysOf(e)[0]).toBe('errors:not_found');
  });

  it('keys a request that got no answer as network', async () => {
    fetchMock.mockRejectedValue(new TypeError('Failed to fetch'));
    const e = await listTasks().catch((x: unknown) => x);
    expect(keysOf(e)[0]).toBe('errors:network');
  });
});

const defs = [
  { id: 'permitRegistration:3:x', key: 'permitRegistration', name: 'Permit Registration' },
];

describe('serviceNameFor', () => {
  it('names a case on the latest version', () => {
    expect(serviceNameFor(defs, 'permitRegistration:3:x', 'permitRegistration')).toBe(
      'Permit Registration',
    );
  });

  it('names a case on an older version by its key, not the technical key', () => {
    expect(serviceNameFor(defs, 'permitRegistration:1:old', 'permitRegistration')).toBe(
      'Permit Registration',
    );
  });

  it('falls back to the key for an unknown service', () => {
    expect(serviceNameFor(defs, 'other:1:y', 'other')).toBe('other');
  });
});
