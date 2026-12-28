import { useEffect, useState } from 'react';
import { getCaseHistory, type CaseHistory } from '../api/caseHistoryApi';
import { isApproved } from '../api/caseOutcome';
import type { CategoryId } from '../services/categories';
import Rosette from './Rosette';

/**
 * The large rosette behind a case page's header. Reads the case itself, because the form view
 * beside it does not.
 */
export default function CaseHeaderRosette({
  processInstanceId,
  category,
  refreshKey,
}: {
  processInstanceId: string;
  category: CategoryId;
  refreshKey?: number;
}) {
  const [history, setHistory] = useState<CaseHistory | null>(null);

  useEffect(() => {
    let stale = false;
    getCaseHistory(processInstanceId)
      .then((h) => {
        if (!stale) setHistory(h);
      })
      // Case progress on the same page shows the failure.
      .catch((e: unknown) => console.error('Case rosette not drawn.', e));
    return () => {
      stale = true;
    };
  }, [processInstanceId, refreshKey]);

  if (history?.processInstanceId !== processInstanceId) return null;
  return (
    <Rosette
      seed={history.caseNumber ?? history.processInstanceId}
      category={category}
      done={history.stepsDone}
      sealed={isApproved(history)}
    />
  );
}
