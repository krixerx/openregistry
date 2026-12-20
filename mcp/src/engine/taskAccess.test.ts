import { describe, expect, it } from 'vitest';
import { candidateQuery, taskAccess } from './taskAccess';

describe('taskAccess', () => {
  it('lets the assignee submit without asking about candidates', () => {
    expect(taskAccess('bart', 'bart', 0)).toBe('submit');
  });

  it('lets a candidate submit a task assigned to someone else, as on an assisted case', () => {
    expect(taskAccess('bart', 'homer', 1)).toBe('submit');
  });

  it('claims an unassigned task for a candidate first', () => {
    expect(taskAccess(null, 'homer', 1)).toBe('claim_then_submit');
  });

  it('refuses a task assigned to someone else when the caller is no candidate', () => {
    expect(taskAccess('bart', 'lisa', 0)).toBe('TASK_ASSIGNED_TO_OTHER');
  });

  it('refuses an unassigned task when the caller is no candidate', () => {
    expect(taskAccess(null, 'lisa', 0)).toBe('NOT_A_CANDIDATE');
  });

  it('counts candidates of assigned tasks too', () => {
    expect(candidateQuery('t-1', 'homer')).toEqual({
      taskId: 't-1',
      candidateUser: 'homer',
      includeAssignedTasks: 'true',
    });
  });
});
