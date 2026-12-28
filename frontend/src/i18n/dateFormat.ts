/**
 * How the portal shows and types dates. Values stay ISO `YYYY-MM-DD`. Without a format in the
 * catalog the language decides.
 */
export const DATE_FORMATS = ['dd/mm/yyyy', 'mm/dd/yyyy', 'yyyy-mm-dd'] as const;
export type DateFormat = (typeof DATE_FORMATS)[number];

let current: DateFormat | null = null;

/** Null when the catalog has none. */
export function setDateFormat(format: DateFormat | null): void {
  current = format;
}

export function dateFormat(): DateFormat | null {
  return current;
}

const ISO = /^(\d{4})-(\d{2})-(\d{2})$/;
const ISO_START =
  /^(\d{4})-(\d{2})-(\d{2})(?:[T ](\d{2}:\d{2})(?::\d{2}(?:\.\d+)?)?(?:Z|[+-]\d{2}:?\d{2})?)?$/;

export function isoToDisplay(iso: string, format: DateFormat): string {
  const m = ISO.exec(iso);
  if (!m) return iso;
  const [, y, mo, d] = m;
  if (format === 'dd/mm/yyyy') return `${d}/${mo}/${y}`;
  if (format === 'mm/dd/yyyy') return `${mo}/${d}/${y}`;
  return iso;
}

/** Null while the date is not complete. */
export function displayToIso(text: string, format: DateFormat): string | null {
  const t = text.trim();
  if (format === 'yyyy-mm-dd') return ISO.test(t) ? t : null;
  const m = /^(\d{1,2})[/.-](\d{1,2})[/.-](\d{4})$/.exec(t);
  if (!m) return null;
  const [a, b, y] = [m[1].padStart(2, '0'), m[2].padStart(2, '0'), m[3]];
  return format === 'dd/mm/yyyy' ? `${y}-${b}-${a}` : `${y}-${a}-${b}`;
}

/** Formats an ISO date, or a date-time as date and `HH:MM`; anything else stays as it is. */
export function packDate(value: string): string {
  if (!current) return value;
  const m = ISO_START.exec(value);
  if (!m) return value;
  const date = isoToDisplay(`${m[1]}-${m[2]}-${m[3]}`, current);
  return m[4] ? `${date} ${m[4]}` : date;
}

/**
 * Adds the separators while the user types. Deleting one also deletes the digit before it, or
 * backspace would get stuck.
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
  // Shows the user that more follows.
  if (cuts.includes(digits.length) && typed.length > previous.length) out += sep;
  return out;
}
