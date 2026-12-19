import { describe, expect, it, vi } from 'vitest';
import type { TFunction } from 'i18next';
import type { WorklistRow } from '../api/worklist';
import {
  applicantLabel,
  caseReference,
  caseSettled,
  matchesWorklistQuery,
  refetchUntilSettled,
} from './worklistCase';

const t = ((key: string, opts?: { id?: string }) =>
  key === 'tasks:list.caseRef' ? `CASE-${opts?.id}` : key) as unknown as TFunction;

function row(overrides: Partial<WorklistRow> = {}): WorklistRow {
  return {
    processInstanceId: '3f2a9c71-0b1d-4e55-9a10-7d3c2b1a0f00',
    processDefinitionId: 'ePermits:1:x',
    processDefinitionKey: 'ePermits',
    serviceName: 'E-Permits',
    businessKey: null,
    applicantName: 'Marta Quintero',
    startUserId: 'marta',
    startTime: '2026-11-20T10:00:00Z',
    endTime: null,
    status: 'pending',
    currentTask: null,
    waitingOn: null,
    incidents: [],
    isDraft: false,
    awaitingPayment: false,
    assistedBy: null,
    ownerContacts: null,
    ...overrides,
  };
}

const task = { id: 't-2', name: 'Additional review', taskDefinitionKey: 'T2', assignee: null };

describe('caseReference', () => {
  it('shows the business key when the case has one', () => {
    expect(caseReference(t, row({ businessKey: 'ER000001' }))).toBe('ER000001');
  });
  it('falls back to CASE- and the first 8 chars of the instance id', () => {
    expect(caseReference(t, row())).toBe('CASE-3f2a9c71');
    expect(caseReference(t, row({ businessKey: '  ' }))).toBe('CASE-3f2a9c71');
  });
});

describe('matchesWorklistQuery', () => {
  it('matches applicant name or case number, case-insensitively', () => {
    const r = row({ businessKey: 'ER000042' });
    expect(matchesWorklistQuery(r, '')).toBe(true);
    expect(matchesWorklistQuery(r, 'quint')).toBe(true);
    expect(matchesWorklistQuery(r, 'er0000')).toBe(true);
    expect(matchesWorklistQuery(r, 'ER000043')).toBe(false);
    expect(matchesWorklistQuery(row(), 'ER0')).toBe(false);
  });
});

describe('caseSettled', () => {
  it('is false only for an active case with nothing to show yet', () => {
    expect(caseSettled(row())).toBe(false);
    expect(caseSettled(row({ currentTask: task }))).toBe(true);
    expect(caseSettled(row({ endTime: '2026-11-21T10:00:00Z' }))).toBe(true);
    expect(caseSettled(row({ waitingOn: { activityId: 'W', name: 'Wait' } }))).toBe(true);
    expect(caseSettled(undefined)).toBe(true);
  });
});

describe('applicantLabel', () => {
  it('prefers the name from the case data', () => {
    expect(applicantLabel({ applicantName: 'Bart Simpson', startUserId: 'bart' })).toBe(
      'Bart Simpson',
    );
  });
  it('falls back to the username of a self-started case', () => {
    expect(applicantLabel({ applicantName: '', startUserId: 'bart' })).toBe('bart');
  });
  it('never shows the platform id of an unlinked assisted case', () => {
    expect(applicantLabel({ applicantName: '', startUserId: 'person:0b1f' })).toBe('');
  });
});

describe('refetchUntilSettled', () => {
  it('refetches until the next user task appears', async () => {
    const fetchRows = vi
      .fn<() => Promise<WorklistRow[]>>()
      .mockResolvedValueOnce([row()])
      .mockResolvedValueOnce([row()])
      .mockResolvedValueOnce([row({ currentTask: task })]);
    const rows = await refetchUntilSettled(fetchRows, row().processInstanceId, { delayMs: 0 });
    expect(fetchRows).toHaveBeenCalledTimes(3);
    expect(rows[0].currentTask?.id).toBe('t-2');
  });
  it('gives up after the attempt budget', async () => {
    const fetchRows = vi.fn(async () => [row()]);
    await refetchUntilSettled(fetchRows, row().processInstanceId, { attempts: 3, delayMs: 0 });
    expect(fetchRows).toHaveBeenCalledTimes(3);
  });
});
