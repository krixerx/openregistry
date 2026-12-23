import i18n from './index';
import { dateFormat, isoToDisplay } from './dateFormat';

/** Whether formatting options (none = the default style) show a day or a month. */
function showsDate(opts?: Intl.DateTimeFormatOptions): boolean {
  return !opts || opts.day !== undefined || opts.month !== undefined;
}

/** A local date as ISO `YYYY-MM-DD`. */
function localIso(d: Date): string {
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
}

/**
 * BCP-47 locales for Intl formatting, per UI language. Arabic uses the local
 * locale but pins Western (Latin) digits — the convention on local government
 * portals — instead of Eastern Arabic numerals.
 */
const FORMAT_LOCALES: Record<string, string> = {
  en: 'en-GB',
  ar: 'ar-OM-u-nu-latn',
  es: 'es-419',
};

export function uiLocale(): string {
  return FORMAT_LOCALES[i18n.resolvedLanguage ?? 'en'] ?? FORMAT_LOCALES.en;
}

export function formatDate(iso: string | Date, opts?: Intl.DateTimeFormatOptions): string {
  const d = typeof iso === 'string' ? new Date(iso) : iso;
  // The pack's date format replaces every style that shows a day or a month.
  const pack = dateFormat();
  if (pack && showsDate(opts) && !Number.isNaN(d.getTime())) {
    return isoToDisplay(localIso(d), pack);
  }
  return d.toLocaleDateString(
    uiLocale(),
    opts ?? { day: 'numeric', month: 'short', year: 'numeric' },
  );
}

export function formatDateTime(iso: string | Date, opts?: Intl.DateTimeFormatOptions): string {
  const d = typeof iso === 'string' ? new Date(iso) : iso;
  const pack = dateFormat();
  if (pack && showsDate(opts) && !Number.isNaN(d.getTime())) {
    const time = d.toLocaleTimeString(uiLocale(), { hour: '2-digit', minute: '2-digit' });
    return `${isoToDisplay(localIso(d), pack)} ${time}`;
  }
  return d.toLocaleString(
    uiLocale(),
    opts ?? { day: 'numeric', month: 'short', year: 'numeric', hour: '2-digit', minute: '2-digit' },
  );
}

export function formatCurrency(amount: number, currency = 'EUR'): string {
  return amount.toLocaleString(uiLocale(), { style: 'currency', currency });
}

export function formatNumber(n: number, opts?: Intl.NumberFormatOptions): string {
  return n.toLocaleString(uiLocale(), opts);
}

/** A date without a time (`YYYY-MM-DD`): `new Date` would read it as UTC and can show the day before. */
export function formatDay(isoDate: string): string {
  const [year, month, day] = isoDate.split('-').map(Number);
  return formatDate(new Date(year, month - 1, day));
}
