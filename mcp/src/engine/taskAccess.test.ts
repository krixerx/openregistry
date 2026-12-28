import { describe, expect, it } from 'vitest';
import { submitRefusal } from './taskAccess';

describe('submitRefusal', () => {
  it('names another assignee as the reason', () => {
    expect(submitRefusal(404, 'bart', 'lisa')?.code).toBe('TASK_ASSIGNED_TO_OTHER');
  });

  it('says the caller is no candidate when nobody has the task', () => {
    expect(submitRefusal(404, null, 'lisa')).toMatchObject({
      status: 404,
      code: 'NOT_A_CANDIDATE',
      retryable: false,
    });
  });

  it('leaves the answer alone when the caller had the task, which is then gone', () => {
    expect(submitRefusal(404, 'bart', 'bart')).toBeNull();
  });

  it.each([400, 403, 409, 502, 503])('leaves a %i answer to its own code', (status) => {
    expect(submitRefusal(status, null, 'lisa')).toBeNull();
  });
});
