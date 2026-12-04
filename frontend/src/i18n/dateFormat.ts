/**
 * The pack's date format (catalog `dateFormat`): how every
 * date is shown and typed in the SPA. Values stay ISO `YYYY-MM-DD` in the
 * engine; only display and input change. Without a pack format nothing
 * changes: dates show as before (locale text, native date inputs).
 */
export const DATE_FORMATS = ['dd/mm/yyyy', 'mm/dd/yyyy', 'yyyy-mm-dd'] as const;
export type DateFormat = (typeof DATE_FORMATS)[number];

let current: DateFormat | null = null;

/** Set from the loaded catalog (null: no pack format). */
export function setDateFormat(format: DateFormat | null): void {
  current = format;
}

export function dateFormat(): DateFormat | null {
  return current;
}

const ISO = /^(\d{4})-(\d{2})-(\d{2})$/;
const ISO_START =
  /^(\d{4})-(\d{2})-(\d{2})(?:[T ](\d{2}:\d{2})(?::\d{2}(?:\.\d+)?)?(?:Z|[+-]\d{2}:?\d{2})?)?$/;

/** An ISO date `YYYY-MM-DD` in the given format. */
export function isoToDisplay(iso: string, format: DateFormat): string {
  const m = ISO.exec(iso);
  if (!m) return iso;
  const [, y, mo, d] = m;
  if (format === 'dd/mm/yyyy') return `${d}/${mo}/${y}`;
  if (format === 'mm/dd/yyyy') return `${mo}/${d}/${y}`;
  return iso;
}

/** A typed date in the given format as ISO, or null while it is not a complete one. */
export function displayToIso(text: string, format: DateFormat): string | null {
  const t = text.trim();
  if (format === 'yyyy-mm-dd') return ISO.test(t) ? t : null;
  const m = /^(\d{1,2})[/.-](\d{1,2})[/.-](\d{4})$/.exec(t);
  if (!m) return null;
  const [a, b, y] = [m[1].padStart(2, '0'), m[2].padStart(2, '0'), m[3]];
  return format === 'dd/mm/yyyy' ? `${y}-${b}-${a}` : `${y}-${a}-${b}`;
}

/**
 * A shown value with the pack format applied to an ISO date or date-time
 * (`YYYY-MM-DD`, optionally `THH:MM…`, shown as the date and `HH:MM`); any
 * other value, or no pack format, unchanged.
 */
export function packDate(value: string): string {
  if (!current) return value;
  const m = ISO_START.exec(value);
  if (!m) return value;
  const date = isoToDisplay(`${m[1]}-${m[2]}-${m[3]}`, current);
  return m[4] ? `${date} ${m[4]}` : date;
}

/**
 * Typed digits in the pack format with its separators added: `22112026` reads
 * `22/11/2026` (`2026-11-22` for yyyy-mm-dd). Deleting a separator deletes the
 * digit before it, so backspace never sticks on a `/`.
 */
export function maskDate(typed: string, format: DateFormat, previous = ''): string {
  let digits = typed.replace(/\D/g, '');
  const sep = format === 'yyyy-mm-dd' ? '-' : '/';
  const cuts = format === 'yyyy-mm-dd' ? [4, 6] : [2, 4];
  if (typed.length < previous.length && previous.endsWith(sep) && !typed.endsWith(sep)) {
    digits = digits.slice(0, -1);
  }
  digits = digits.slice(0, 8);
  let out = '';
  for (let i = 0; i < digits.length; i++) {
    if (cuts.includes(i)) out += sep;
    out += digits[i];
  }
  // A complete group gets its separator at once, as a hint to go on.
  if (cuts.includes(digits.length) && typed.length > previous.length) out += sep;
  return out;
}
