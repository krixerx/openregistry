import { useCallback, useRef } from 'react';

/**
 * For reads that can overlap: take a ticket before the request; after it, the ticket says
 * whether no later request's answer has been applied yet, and claims that place.
 */
export function useNewest(): () => () => boolean {
  const issued = useRef(0);
  const applied = useRef(0);
  return useCallback(() => {
    const mine = ++issued.current;
    return () => {
      if (mine < applied.current) return false;
      applied.current = mine;
      return true;
    };
  }, []);
}
