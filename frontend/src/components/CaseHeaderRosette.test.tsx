// @vitest-environment happy-dom
import { act } from 'react';
import { createRoot } from 'react-dom/client';
import { describe, expect, it, vi } from 'vitest';
import type { CaseHistory } from '../api/caseHistoryApi';

vi.mock('../api/caseHistoryApi', () => ({ getCaseHistory: vi.fn() }));
vi.mock('../api/caseOutcome', () => ({ isApproved: (h: CaseHistory) => h.status === 'completed' }));

const { getCaseHistory } = await import('../api/caseHistoryApi');
const { default: CaseHeaderRosette } = await import('./CaseHeaderRosette');

describe('CaseHeaderRosette', () => {
  it('seals the rosette it already shows when the case is approved', async () => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    const history = (status: string) =>
      ({ processInstanceId: 'p', caseNumber: 'VR1', stepsDone: 2, status }) as CaseHistory;
    const host = document.createElement('div');
    const root = createRoot(host);
    const draw = (refreshKey: number) =>
      act(async () => {
        root.render(
          <CaseHeaderRosette processInstanceId="p" category="travel" refreshKey={refreshKey} />,
        );
      });

    vi.mocked(getCaseHistory).mockResolvedValue(history('running'));
    await draw(0);
    const rosette = host.querySelector('.rosette');
    expect(rosette?.classList).not.toContain('sealed');

    vi.mocked(getCaseHistory).mockResolvedValue(history('completed'));
    await draw(1);
    expect(host.querySelector('.rosette')).toBe(rosette);
    expect(rosette?.classList).toContain('sealed');
    act(() => root.unmount());
  });
});
