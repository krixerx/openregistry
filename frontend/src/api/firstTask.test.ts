import { beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('./camundaClient', () => ({ listTasksByInstance: vi.fn() }));

import { listTasksByInstance } from './camundaClient';
import { firstTaskId } from './firstTask';

beforeEach(() => vi.mocked(listTasksByInstance).mockReset());

describe('firstTaskId', () => {
  it('polls until an asynchronously created task appears', async () => {
    vi.mocked(listTasksByInstance)
      .mockResolvedValueOnce([])
      .mockResolvedValueOnce([])
      .mockResolvedValueOnce([{ id: 'late' } as never]);
    expect(await firstTaskId('p', () => false, { delayMs: 1 })).toBe('late');
    expect(listTasksByInstance).toHaveBeenCalledTimes(3);
  });

  it('gives up after the attempts', async () => {
    vi.mocked(listTasksByInstance).mockResolvedValue([]);
    expect(await firstTaskId('p', () => false, { attempts: 3, delayMs: 1 })).toBeNull();
    expect(listTasksByInstance).toHaveBeenCalledTimes(3);
  });
});
