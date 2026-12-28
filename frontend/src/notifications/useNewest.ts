import { useCallback, useRef } from 'react';

/**
 * For reads that can overlap. Call it before the request; the function it returns says whether to
 * use the answer, which is false once a later one has been used.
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
