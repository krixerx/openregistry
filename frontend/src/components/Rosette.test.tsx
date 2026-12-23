import { renderToStaticMarkup } from 'react-dom/server';
import { describe, expect, it } from 'vitest';
import Rosette from './Rosette';
import { rosettePaths } from './rosettePaths';

function markup(done?: number, sealed = false): string {
  return renderToStaticMarkup(
    <Rosette seed="VR000417" category="travel" done={done} sealed={sealed} />,
  );
}

/** For each ring from the edge inwards, whether it is strong. */
function strongRings(html: string): boolean[] {
  const rings = html.split('</svg>')[0].match(/<path[^>]*>/g) ?? [];
  return rings.map((ring) => ring.includes('class="done"'));
}

describe('Rosette', () => {
  it('draws the same shape for the same case', () => {
    expect(rosettePaths('VR000417', 'fine')).toEqual(rosettePaths('VR000417', 'fine'));
  });

  it('draws a different first ring for each of a run of consecutive case numbers', () => {
    const first = (n: number) => rosettePaths(`VR${String(n).padStart(6, '0')}`, 'coarse')[0];
    for (let n = 1; n < 1000; n++) expect(first(n)).not.toEqual(first(n + 1));
  });

  it('draws the whole pattern pale before any step is done', () => {
    expect(strongRings(markup(0))).toEqual([false, false, false, false]);
  });

  it('makes one ring strong per step done, from the edge inwards', () => {
    expect(strongRings(markup(1))).toEqual([true, false, false, false]);
    expect(strongRings(markup(3))).toEqual([true, true, true, false]);
    expect(strongRings(markup(6))).toEqual([true, true, true, true]);
  });

  it('completes and seals an approved case however few steps it took', () => {
    expect(strongRings(markup(2, true))).toEqual([true, true, true, true]);
    expect(markup(2, true)).toContain('sealed');
  });

  it('does not seal a case with every ring strong but no approval', () => {
    expect(markup(6)).not.toContain('sealed');
  });

  it('shows a service without steps whole and unsealed', () => {
    expect(strongRings(markup())).toEqual([true, true, true, true]);
    expect(markup()).not.toContain('sealed');
  });

  it('is hidden from assistive technology', () => {
    expect(markup(3)).toContain('aria-hidden="true"');
  });

  it('draws no service icon where the centre is to stay empty', () => {
    expect(markup(3)).toContain('lucide');
    const bare = renderToStaticMarkup(<Rosette seed="VR000417" category="travel" icon={false} />);
    expect(bare).not.toContain('lucide');
    expect(bare).toContain('rosette-centre');
  });

  it('reads as an image with its text where one is given', () => {
    const html = renderToStaticMarkup(
      <Rosette seed="VR000417" category="travel" label="Pattern on the certificate" />,
    );
    expect(html).toContain('role="img"');
    expect(html).toContain('aria-label="Pattern on the certificate"');
    expect(html.split('<svg')[0]).not.toContain('aria-hidden');
  });
});
