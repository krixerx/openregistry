/**
 * Keeps digits and, if `decimal`, one separator with two places. A `max` of 42 allows two whole
 * digits; a value over it still gets the range message.
 */
export function maskNumber(raw: string, max?: number, decimal = false): string {
  let text = raw.replace(',', '.');
  text = decimal ? text.replace(/[^0-9.]/g, '') : text.replace(/[^0-9]/g, '');
  const dot = text.indexOf('.');
  let whole = dot === -1 ? text : text.slice(0, dot);
  let fraction = dot === -1 ? null : text.slice(dot + 1).replace(/\./g, '');
  if (max !== undefined && Number.isFinite(max) && max >= 0) {
    whole = whole.slice(0, String(Math.trunc(max)).length);
  }
  if (fraction !== null) fraction = fraction.slice(0, 2);
  return fraction === null ? whole : `${whole}.${fraction}`;
}
