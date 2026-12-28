import { useMemo } from 'react';
import { CategoryIcon } from '../services/CategoryIcon';
import type { CategoryId } from '../services/categories';
import { CENTRE_RADIUS, DISC_RADIUS, rosettePaths, type RosetteDetail } from './rosettePaths';

/**
 * A line pattern shaped by the case number: rings of done steps are strong, and approval makes it a
 * solid seal. Decoration only, never proof that a document is genuine.
 */
export interface RosetteProps {
  /** The case number, else the case id; for a service, its key. */
  seed: string;
  category: CategoryId;
  /** Without it every ring is strong. */
  done?: number;
  sealed?: boolean;
  /** `coarse` for lists. CSS sets the size with `--rosette-size`. */
  detail?: RosetteDetail;
  /** False leaves the middle empty, as on a certificate. */
  icon?: boolean;
  /** For screen readers, where the rosette says something of its own. */
  label?: string;
}

export default function Rosette({
  seed,
  category,
  done = Infinity,
  sealed = false,
  detail = 'fine',
  icon = true,
  label,
}: RosetteProps) {
  const paths = useMemo(() => rosettePaths(seed, detail), [seed, detail]);
  return (
    <span
      className={`rosette ${detail} cat-${category}${sealed ? ' sealed' : ''}`}
      {...(label ? { role: 'img', 'aria-label': label } : { 'aria-hidden': true })}
    >
      <svg className="rosette-lines" viewBox="-100 -100 200 200" aria-hidden="true">
        <circle className="rosette-disc" r={DISC_RADIUS} />
        {paths.map((d, ring) => (
          <path key={ring} className={sealed || ring < done ? 'done' : undefined} d={d} />
        ))}
        <circle className="rosette-centre" r={CENTRE_RADIUS} />
      </svg>
      {icon && <CategoryIcon id={category} />}
    </span>
  );
}
