/**
 * One condition: one source (`field`, `variable` or, in a row, `column`) and one test. It decides
 * what the form shows and checks; the engine's value schema has the last word.
 */
export interface Predicate {
  field?: string;
  variable?: string;
  column?: string;
  in?: string[];
  notIn?: string[];
  empty?: boolean;
  olderThanHours?: number;
  withTime?: string;
}

export type When = Predicate | { allOf: Predicate[] } | { anyOf: Predicate[] };

export interface ConditionContext {
  inputs: Record<string, unknown>;
  data: Record<string, unknown>;
  row?: Record<string, unknown>;
  /** For `olderThanHours`; tests set it. */
  now?: Date;
}

export type Sources = 'form' | 'column';

const NAME = /^[A-Za-z][A-Za-z0-9_]{0,62}$/;
const VALUE = /^[A-Za-z0-9_.:@ -]{0,100}$/;
const PREDICATE_KEYS = [
  'field',
  'variable',
  'column',
  'in',
  'notIn',
  'empty',
  'olderThanHours',
  'withTime',
];

export class InvalidCondition extends Error {}

function fail(message: string): never {
  throw new InvalidCondition(message);
}

function values(raw: unknown, what: string): string[] {
  if (!Array.isArray(raw) || raw.length === 0 || raw.length > 50) {
    fail(`${what} must be a list of 1 to 50 values`);
  }
  return raw.map((v, i) => {
    if (typeof v !== 'string' || !VALUE.test(v)) fail(`${what}[${i}] is invalid`);
    return v;
  });
}

function name(raw: unknown, what: string): string {
  if (typeof raw !== 'string' || !NAME.test(raw)) fail(`${what} is invalid`);
  return raw;
}

function predicate(raw: unknown, what: string, sources: Sources): Predicate {
  if (typeof raw !== 'object' || raw === null || Array.isArray(raw))
    fail(`${what} must be an object`);
  const p = raw as Record<string, unknown>;
  const unknownKey = Object.keys(p).find((k) => !PREDICATE_KEYS.includes(k));
  if (unknownKey) fail(`${what} has an unknown key '${unknownKey}'`);
  const named = (['field', 'variable', 'column'] as const).filter((k) => p[k] !== undefined);
  if (named.length !== 1) fail(`${what} names exactly one of field, variable, column`);
  if (sources === 'form' && named[0] === 'column') fail(`${what}.column is only for a rows column`);
  if (sources === 'column' && named[0] !== 'column') fail(`${what} in a column names a column`);
  const tests = (['in', 'notIn', 'empty', 'olderThanHours'] as const).filter(
    (k) => p[k] !== undefined,
  );
  if (tests.length !== 1) fail(`${what} has exactly one of in, notIn, empty, olderThanHours`);
  const out: Predicate = { [named[0]]: name(p[named[0]], `${what}.${named[0]}`) };
  if (p.in !== undefined) out.in = values(p.in, `${what}.in`);
  if (p.notIn !== undefined) out.notIn = values(p.notIn, `${what}.notIn`);
  if (p.empty !== undefined) {
    if (typeof p.empty !== 'boolean') fail(`${what}.empty must be true or false`);
    out.empty = p.empty;
  }
  if (p.olderThanHours !== undefined) {
    if (named[0] !== 'field') fail(`${what}.olderThanHours needs a field`);
    const h = p.olderThanHours;
    if (!Number.isInteger(h) || (h as number) < 1 || (h as number) > 100000) {
      fail(`${what}.olderThanHours must be an integer from 1 to 100000`);
    }
    out.olderThanHours = h as number;
    if (p.withTime !== undefined) out.withTime = name(p.withTime, `${what}.withTime`);
  } else if (p.withTime !== undefined) {
    fail(`${what}.withTime needs olderThanHours`);
  }
  return out;
}

/** Refuses anything outside the shape. */
export function parseWhen(raw: unknown, what: string, sources: Sources = 'form'): When {
  if (typeof raw !== 'object' || raw === null || Array.isArray(raw))
    fail(`${what} must be an object`);
  const r = raw as Record<string, unknown>;
  for (const combinator of ['allOf', 'anyOf'] as const) {
    if (r[combinator] === undefined) continue;
    if (Object.keys(r).length !== 1) fail(`${what}.${combinator} stands alone`);
    const list = r[combinator];
    if (!Array.isArray(list) || list.length < 1 || list.length > 10) {
      fail(`${what}.${combinator} must be a list of 1 to 10 predicates`);
    }
    const items = list.map((p, i) => predicate(p, `${what}.${combinator}[${i}]`, sources));
    return combinator === 'allOf' ? { allOf: items } : { anyOf: items };
  }
  return predicate(raw, what, sources);
}

export function fieldsOf(when: When): string[] {
  const items = 'allOf' in when ? when.allOf : 'anyOf' in when ? when.anyOf : [when];
  return items.flatMap((p) => [p.field, p.withTime].filter((f): f is string => !!f));
}

export function columnsOf(when: When): string[] {
  const items = 'allOf' in when ? when.allOf : 'anyOf' in when ? when.anyOf : [when];
  return items.flatMap((p) => (p.column ? [p.column] : []));
}

/** Booleans become `true` / `false`. */
function asText(value: unknown): string {
  if (value === null || value === undefined) return '';
  if (typeof value === 'string') return value.trim();
  if (typeof value === 'number' || typeof value === 'boolean') return String(value);
  return '';
}

function isEmpty(value: unknown): boolean {
  if (Array.isArray(value)) return value.length === 0;
  if (typeof value === 'object' && value !== null) return false;
  return asText(value) === '';
}

const DATE = /^(\d{4})-(\d{2})-(\d{2})$/;
const TIME = /^([01]\d|2[0-3]):([0-5]\d)$/;

/** On this device; null when it is not a valid date or time. */
export function localMoment(date: string, time?: string): Date | null {
  const d = DATE.exec(date);
  if (!d) return null;
  const t = time ? TIME.exec(time) : null;
  if (time && !t) return null;
  const moment = new Date(
    Number(d[1]),
    Number(d[2]) - 1,
    Number(d[3]),
    t ? Number(t[1]) : 0,
    t ? Number(t[2]) : 0,
  );
  return moment.getMonth() === Number(d[2]) - 1 ? moment : null;
}

function holds(p: Predicate, ctx: ConditionContext): boolean {
  const value = p.field
    ? ctx.inputs[p.field]
    : p.variable
      ? ctx.data[p.variable]
      : ctx.row?.[p.column ?? ''];
  if (p.olderThanHours !== undefined) {
    const time = p.withTime ? asText(ctx.inputs[p.withTime]) : undefined;
    const moment = localMoment(asText(value), time || undefined);
    if (!moment) return false;
    const now = (ctx.now ?? new Date()).getTime();
    return now - moment.getTime() > p.olderThanHours * 3600_000;
  }
  if (p.empty !== undefined) return isEmpty(value) === p.empty;
  const text = asText(value);
  if (p.in) return p.in.includes(text);
  return !p.notIn!.includes(text);
}

/** No condition always holds. */
export function evaluate(when: When | undefined, ctx: ConditionContext): boolean {
  if (!when) return true;
  if ('allOf' in when) return when.allOf.every((p) => holds(p, ctx));
  if ('anyOf' in when) return when.anyOf.some((p) => holds(p, ctx));
  return holds(when, ctx);
}
