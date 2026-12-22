import { renderToStaticMarkup } from 'react-dom/server';
import { describe, expect, it } from 'vitest';
import CaseRosette from './CaseRosette';
import { rosettePaths } from './rosette';

function markup(rings: number, sealed = false): string {
  return renderToStaticMarkup(
    <CaseRosette seed="VR000417" category="travel" rings={rings} sealed={sealed} size={88} />,
  );
}

describe('CaseRosette', () => {
  it('draws the same shape for the same case', () => {
    expect(rosettePaths('VR000417', 4, 6)).toEqual(rosettePaths('VR000417', 4, 6));
  });

  it('keeps the rings a case already has when a step is added', () => {
    expect(rosettePaths('VR000417', 4, 6).slice(0, 3)).toEqual(rosettePaths('VR000417', 3, 6));
  });

  it('draws a different first ring for each of a run of consecutive case numbers', () => {
    for (let n = 1; n < 1000; n++) {
      const number = (i: number) => `VR${String(i).padStart(6, '0')}`;
      expect(rosettePaths(number(n), 1, 3)).not.toEqual(rosettePaths(number(n + 1), 1, 3));
    }
  });

  it('draws one ring per step done, at most five', () => {
    const ringPaths = (rings: number) => markup(rings).split('</svg>')[0].match(/<path/g) ?? [];
    expect([0, 2, 5, 6].map((n) => ringPaths(n).length)).toEqual([0, 2, 5, 5]);
  });

  it('seals only an approved case', () => {
    expect(markup(3, true)).toContain('class="rosette cat-travel sealed"');
    expect(markup(3)).toContain('class="rosette cat-travel"');
  });

  it('shows the service icon while at most two rings are drawn', () => {
    expect(markup(2)).toContain('lucide');
    expect(markup(3)).not.toContain('lucide');
  });

  it('is hidden from assistive technology', () => {
    expect(markup(3)).toContain('aria-hidden="true"');
  });
});
