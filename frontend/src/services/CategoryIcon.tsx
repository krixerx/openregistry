import {
  BriefcaseBusiness,
  CarFront,
  FileText,
  HeartHandshake,
  House,
  Users,
  type LucideIcon,
} from 'lucide-react';
import type { CategoryId } from './categories';

const ICONS: Record<CategoryId, LucideIcon> = {
  business: BriefcaseBusiness,
  family: Users,
  property: House,
  travel: CarFront,
  social: HeartHandshake,
  other: FileText,
};

/** The icon of a category, the same everywhere. */
export function CategoryIcon({ id, size = 24 }: { id: CategoryId; size?: number }) {
  const Icon = ICONS[id];
  return <Icon size={size} aria-hidden="true" />;
}
