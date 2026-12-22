import { useEffect, useState } from 'react';
import { getCaseHistory, type CaseHistory } from '../api/caseHistoryApi';
import { isApproved } from '../api/caseOutcome';
import type { CategoryId } from '../services/categories';
import CaseRosette from './CaseRosette';

/**
 * The rosette in the case page's header. Reads the case itself, because the
 * form view beside it never loads the history.
 */
export default function CaseHeaderRosette({
  processInstanceId,
  category,
}: {
  processInstanceId: string;
  category: CategoryId;
}) {
  const [history, setHistory] = useState<CaseHistory | null>(null);

  useEffect(() => {
    let stale = false;
    setHistory(null);
    getCaseHistory(processInstanceId)
      .then((h) => {
        if (!stale) setHistory(h);
      })
      // Case progress on the same page reports this failure; the decoration just stays away.
      .catch((e: unknown) => console.error('Case rosette not drawn.', e));
    return () => {
      stale = true;
    };
  }, [processInstanceId]);

  if (!history) return null;
  return (
    <CaseRosette
      seed={history.caseNumber ?? history.processInstanceId}
      category={category}
      rings={history.stepsDone}
      sealed={isApproved(history)}
      size={88}
    />
  );
}
