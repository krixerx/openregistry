/**
 * The life-event categories. catalog.json puts each service in one; an unknown service goes to
 * `other`. Each needs an icon in CategoryIcon.tsx.
 */

import type { CategoryId } from '../pack/catalog';

export type { CategoryId } from '../pack/catalog';
export { categoryOf } from '../pack/catalog';

export interface Category {
  id: CategoryId;
  name: string;
  /** Shown under the name. */
  blurb: string;
}

export const CATEGORIES: Category[] = [
  {
    id: 'business',
    name: 'Business & Trade',
    blurb: 'Register a business, change ownership, file declarations.',
  },
  {
    id: 'family',
    name: 'Family & Civil Status',
    blurb: 'Birth, marriage, name changes, family certificates.',
  },
  { id: 'property', name: 'Property & Land', blurb: 'Land titles, transfers, building permits.' },
  {
    id: 'travel',
    name: 'Travel & Identity',
    blurb: 'Passports, ID cards, vehicle registrations, residence permits.',
  },
  {
    id: 'social',
    name: 'Social & Health',
    blurb: 'Benefits, health entitlements, support requests.',
  },
  {
    id: 'other',
    name: 'Other Services',
    blurb: 'Anything that does not fit the categories above.',
  },
];
