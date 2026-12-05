/**
 * A number as it is typed: only digits (and, for a decimal field, one decimal
 * separator, `,` read as `.`), and no more whole digits than the field's
 * maximum has — weeks 22–42 take two, a weight up to 9000 four. Out-of-range
 * values that fit still show the field's own range message.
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
