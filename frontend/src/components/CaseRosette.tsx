import { useMemo } from 'react';
import { CategoryIcon } from '../services/CategoryIcon';
import type { CategoryId } from '../services/categories';
import { EDGE_RADIUS, rosettePaths } from './rosette';

/**
 * A case's own mark: a line rosette shaped by its case number, with a ring per
 * step done, from the edge inwards, and a solid edge once approved. The
 * service's icon fills the middle until the rings need the room. Decoration
 * only, never proof of authenticity, so assistive technology skips it.
 */
export interface CaseRosetteProps {
  /** The case number, or the process instance id of a case without one. */
  seed: string;
  /** The service's category, for the icon. */
  category: CategoryId;
  /** Steps done. */
  rings: number;
  /** The case is approved. */
  sealed: boolean;
  /** Width and height in pixels. */
  size: number;
}

/** Below this size, fewer and thicker lines keep the pattern legible. */
const SMALL = 60;

/** Rings that still leave room for the icon. */
const RINGS_AROUND_ICON = 2;

export default function CaseRosette({ seed, category, rings, sealed, size }: CaseRosetteProps) {
  const small = size < SMALL;
  const paths = useMemo(() => rosettePaths(seed, rings, small ? 3 : 6), [seed, rings, small]);
  return (
    <span className={`rosette cat-${category}${sealed ? ' sealed' : ''}`} aria-hidden="true">
      <svg
        className="rosette-lines"
        viewBox="-100 -100 200 200"
        width={size}
        height={size}
        strokeWidth={small ? 2.6 : 1.3}
      >
        <circle className="rosette-edge" r={EDGE_RADIUS} />
        {paths.map((d, ring) => (
          <path key={ring} d={d} />
        ))}
      </svg>
      {rings <= RINGS_AROUND_ICON && <CategoryIcon id={category} size={Math.round(size * 0.36)} />}
    </span>
  );
}
