import { useMemo } from 'react';
import { CategoryIcon } from '../services/CategoryIcon';
import type { CategoryId } from '../services/categories';
import { CENTRE_RADIUS, DISC_RADIUS, rosettePaths, type RosetteDetail } from './rosettePaths';

/**
 * A line rosette in the service's colour, around the service's icon. A case's
 * rosette is shaped by its case number: the rings of the steps done are strong,
 * the others pale, and approval turns the whole into a solid seal. Decoration
 * only, never proof of authenticity: assistive technology skips it unless it is given a label.
 */
export interface RosetteProps {
  /** What shapes it: the case number, else the process instance id; for a service, its key. */
  seed: string;
  category: CategoryId;
  /** Steps done; a service's own rosette leaves it out and shows every ring strong. */
  done?: number;
  /** The case is approved. */
  sealed?: boolean;
  /** `coarse` for list rows. The size itself is set in CSS with `--rosette-size`. */
  detail?: RosetteDetail;
  /** False leaves the centre empty, as on a certificate. */
  icon?: boolean;
  /** The text equivalent, where the rosette says something of its own. */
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
