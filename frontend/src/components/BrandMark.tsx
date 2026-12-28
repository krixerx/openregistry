import { Landmark } from 'lucide-react';
import { logoUrl } from '../pack/brand';

/**
 * The brand's logo, or the core mark without one. It has no alt text, because the brand name stands
 * beside it.
 */
export default function BrandMark() {
  const url = logoUrl('light');
  if (url) return <img className="brand-logo" src={url} alt="" aria-hidden="true" />;
  return (
    <span className="brand-mark" aria-hidden="true">
      <Landmark />
    </span>
  );
}
