/** The kinds with a sentence of their own; any other gets the general one. */
const KNOWN = ['certificate_issued', 'sent_back', 'payment_due', 'certificate_withdrawn'];

export function kindKey(kind: string): string {
  return `notifications:kind.${KNOWN.includes(kind) ? kind : 'other'}`;
}
