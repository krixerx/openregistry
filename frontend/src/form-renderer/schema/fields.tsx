import { createContext, useContext, useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { CalendarDays } from 'lucide-react';
import type { TFunction } from 'i18next';
import FileUpload from '../../components/FileUpload';
import { ApiError, call } from '../../api/apiError';
import { errorReason } from '../../i18n/errorText';
import { formatCurrency, formatNumber } from '../../i18n/format';
import { dateFormat, displayToIso, isoToDisplay, maskDate, packDate } from '../../i18n/dateFormat';
import {
  interpolation,
  present,
  type Column,
  type Field,
  type Format,
  type SourceParent,
} from './definition';
import { evaluate } from './conditions';
import { ReadOnlyAnswer, readOnlyAsText } from './readonly';
import { maskNumber } from './numberMask';
import {
  cellBroken,
  columnShown,
  emptyRow,
  today,
  type Contact,
  type InputValue,
  type TableRow,
  type UploadValue,
} from './values';
import { TabList, tabIds } from './tabs';

/** Where the backend serves registries (`RegistryController`). */
const REGISTRY_PATH = '/api/public/registry';

/** A variable as displayed: `—` when absent, otherwise per format. */
export function formatted(value: unknown, format: Format, t: TFunction): string {
  if (!present(value)) return '—';
  const n = Number(value);
  switch (format) {
    case 'currency':
      return Number.isFinite(n) ? formatCurrency(n) : String(value);
    case 'currencyWhole':
      return Number.isFinite(n)
        ? formatNumber(n, { style: 'currency', currency: 'EUR', maximumFractionDigits: 0 })
        : String(value);
    case 'number':
      return Number.isFinite(n) ? formatNumber(n) : String(value);
    case 'decision':
      return value === 'approve' ? t('common:status.approved') : t('common:status.sentBack');
    default:
      return packDate(String(value));
  }
}

/**
 * A date typed in the pack's format (catalog `dateFormat`) instead of the
 * browser's date input: the form holds ISO `YYYY-MM-DD` once the text is a
 * complete date, and the typed text otherwise (then refused as a wrong date).
 */
function PackDateInput({
  value,
  onChange,
  disabled,
  invalid,
  label,
  max,
  className = 'field-input field-input-short',
}: {
  value: string;
  onChange: (value: string) => void;
  disabled: boolean;
  invalid?: boolean;
  label?: string;
  className?: string;
  /** `YYYY-MM-DD`: the latest date the calendar offers (e.g. today). */
  max?: string;
}) {
  const format = dateFormat()!;
  const shown = (v: string) => (/^\d{4}-\d{2}-\d{2}$/.test(v) ? isoToDisplay(v, format) : v);
  const [text, setText] = useState(() => shown(value));
  // A value set from elsewhere (a filled cell, a reset) replaces the text.
  useEffect(() => {
    setText((t) => ((displayToIso(t, format) ?? t) === value ? t : shown(value)));
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [value, format]);
  const pickerRef = useRef<HTMLInputElement>(null);
  const { t } = useTranslation('common');
  const set = (iso: string) => {
    setText(shown(iso));
    onChange(iso);
  };
  return (
    <span className="pack-date">
      <span className="pack-date-field">
        <input
          className={`${className} pack-date-input`}
          type="text"
          inputMode="numeric"
          dir="ltr"
          placeholder={t(`dateInput.placeholder.${format}`, { defaultValue: format })}
          maxLength={10}
          value={text}
          onChange={(e) => {
            const typed = maskDate(e.target.value, format, text);
            setText(typed);
            onChange(displayToIso(typed, format) ?? typed);
          }}
          disabled={disabled}
          aria-invalid={invalid}
          aria-label={label}
        />
        {!disabled && (
          <>
            {/* The browser's own calendar, opened by the icon inside the field (as the time
                field's clock); the text stays in the pack format. */}
            <input
              ref={pickerRef}
              className="pack-date-picker"
              type="date"
              tabIndex={-1}
              aria-hidden="true"
              max={max}
              value={/^\d{4}-\d{2}-\d{2}$/.test(value) ? value : ''}
              onChange={(e) => e.target.value && set(e.target.value)}
            />
            <button
              type="button"
              className="pack-date-icon"
              aria-label={t('dateInput.calendar')}
              title={t('dateInput.calendar')}
              onClick={() => pickerRef.current?.showPicker?.()}
            >
              <CalendarDays size={18} aria-hidden="true" />
            </button>
          </>
        )}
      </span>
    </span>
  );
}

interface InputProps {
  field: Field;
  value: InputValue;
  data: Record<string, unknown>;
  onChange: (value: InputValue) => void;
  readOnly: boolean;
  /** Disabled by the field's `disabledWhen`, still a form field (not the read-only view). */
  locked?: boolean;
  autoFocus: boolean;
  t: TFunction;
  /** The field's error message after a refused submit; marks the field. */
  message?: string;
  /** A cascading select's parent choice. */
  parentValue?: string;
}

/** The wrapper class of a field: its base class, plus `field-invalid` while it carries a message. */
function fieldClass(base: string, message?: string): string {
  return message ? `${base} field-invalid` : base;
}

/** Whether required fields show an asterisk (the definition's `markRequired`, 3.5). */
export const MarkRequired = createContext(false);

/** Whether hints sit below the control (the definition's `hints: "below"`). */
export const HintsBelow = createContext(false);

/**
 * A field's hint in the small muted font: drawn where `at` says, `above`
 * (under the label, the default) or `below` (under the control), so each
 * field type calls it twice and exactly one draws.
 */
function Hint({
  text,
  at,
  as = 'span',
}: {
  text?: string;
  at: 'above' | 'below';
  as?: 'span' | 'p';
}) {
  const below = useContext(HintsBelow);
  if (!text || (at === 'below') !== below) return null;
  const className = below
    ? 'field-hint field-hint-below muted'
    : as === 'p'
      ? 'field-hint'
      : 'field-hint muted';
  return as === 'p' ? (
    <p className={className}>{text}</p>
  ) : (
    <span className={className}>{text}</span>
  );
}

/** Whether a field must be filled: a required message, or a radio that starts at a choice. */
export function fieldRequired(field: Field): boolean {
  if (field.requiredMessage) return true;
  return field.type === 'radio' && field.default !== '';
}

/** The asterisk after a required field's label, when the form marks them. */
function RequiredMark({ required }: { required: boolean }) {
  const mark = useContext(MarkRequired);
  return mark && required ? (
    <span className="field-required" aria-hidden="true">
      {' *'}
    </span>
  ) : null;
}

function Message({ message }: { message?: string }) {
  return message ? <span className="field-message">{message}</span> : null;
}

/** One field of a definition, drawn with the forms' class contract. */
export function FieldInput(props: InputProps) {
  const { field, t } = props;
  if (props.readOnly && readOnlyAsText(field)) {
    return <ReadOnlyAnswer field={field} value={props.value} t={t} />;
  }
  // A complete date after today shows the field's own message at once, not only on submit.
  if (
    field.type === 'date' &&
    !props.message &&
    !props.readOnly &&
    field.notAfterToday &&
    typeof props.value === 'string' &&
    /^\d{4}-\d{2}-\d{2}$/.test(props.value) &&
    props.value > today()
  ) {
    props = {
      ...props,
      message: t(field.rangeMessage ?? 'common:schemaForm.invalidDate'),
    };
  }
  if (field.type === 'file') return <FileField {...props} />;
  if (field.type === 'contacts') return <ContactsField {...props} />;
  if (field.type === 'radio') return <RadioField {...props} />;
  if (field.type === 'rows') return <RowsField {...props} />;
  if (field.type === 'checkbox') return <CheckboxField {...props} />;
  return (
    <label className={fieldClass('field', props.message)}>
      <span className="field-label">
        {t(field.label)}
        <RequiredMark required={fieldRequired(field)} />
      </span>
      <Hint text={field.hint && t(field.hint)} at="above" />
      <Control {...props} />
      <Hint text={field.hint && t(field.hint)} at="below" />
      {field.identity && (
        <span className="field-hint muted">{t('common:identity.fromAccount')}</span>
      )}
      <Message message={props.message} />
    </label>
  );
}

function Control({
  field,
  value,
  data,
  onChange,
  readOnly,
  locked,
  autoFocus,
  t,
  message,
  parentValue,
}: InputProps) {
  const invalid = message ? true : undefined;
  const text = typeof value === 'string' ? value : '';
  const placeholder = field.placeholder ? t(field.placeholder) : undefined;
  switch (field.type) {
    case 'display':
      return (
        <input
          className="field-input"
          value={formatted(data[field.name], field.format, t)}
          disabled
          readOnly
        />
      );
    case 'textarea':
      return (
        <textarea
          className="field-input"
          rows={field.rows ?? 3}
          value={text}
          onChange={(e) => onChange(e.target.value)}
          placeholder={placeholder}
          disabled={readOnly}
          autoFocus={autoFocus}
          aria-invalid={invalid}
        />
      );
    case 'select':
      return (
        <RegistrySelect
          field={field}
          value={text}
          onChange={onChange}
          readOnly={readOnly}
          placeholder={placeholder}
          invalid={invalid}
          parentValue={parentValue ?? ''}
          t={t}
        />
      );
    case 'date':
      if (dateFormat()) {
        return (
          <PackDateInput
            value={text}
            onChange={onChange}
            disabled={readOnly}
            invalid={invalid}
            max={field.notAfterToday ? today() : undefined}
          />
        );
      }
      return (
        <input
          className="field-input field-input-short"
          type="date"
          dir="ltr"
          max={field.notAfterToday ? today() : undefined}
          value={text}
          onChange={(e) => onChange(e.target.value)}
          disabled={readOnly}
          aria-invalid={invalid}
        />
      );
    case 'time':
      return (
        <input
          className="field-input field-input-short"
          type={field.type}
          dir="ltr"
          max={field.notAfterToday ? today() : undefined}
          value={text}
          onChange={(e) => onChange(e.target.value)}
          disabled={readOnly}
          aria-invalid={invalid}
        />
      );
    default:
      if (field.type === 'text' && field.fixedLength) {
        return (
          <FixedLengthInput
            length={field.fixedLength}
            value={text}
            onChange={onChange}
            placeholder={placeholder}
            disabled={readOnly || !!field.identity}
            invalid={invalid}
          />
        );
      }
      return (
        <input
          className="field-input"
          type={field.type === 'email' ? 'email' : 'text'}
          inputMode={field.type === 'number' ? (field.decimal ? 'decimal' : 'numeric') : undefined}
          value={text}
          onChange={(e) =>
            onChange(
              field.type === 'number'
                ? maskNumber(e.target.value, field.max, !!field.decimal)
                : e.target.value,
            )
          }
          placeholder={placeholder}
          disabled={readOnly || locked || field.identity}
          aria-invalid={invalid}
        />
      );
  }
}

/**
 * An input for a value of exactly `length` characters (a personal code). A
 * monospaced underlay repeats what was typed, invisibly, and then shows an
 * underscore for every character still missing, so the user sees at a glance
 * how many are left. While the field is empty and not focused the placeholder
 * shows instead. Codes read left to right, also in the Arabic layout.
 */
function FixedLengthInput({
  length,
  value,
  onChange,
  placeholder,
  disabled,
  invalid,
  numeric,
}: {
  length: number;
  value: string;
  onChange: (value: string) => void;
  placeholder?: string;
  disabled: boolean;
  invalid?: boolean;
  numeric?: boolean;
}) {
  const [focused, setFocused] = useState(false);
  const showMask = focused || value.length > 0;
  return (
    <span className="fixed-length" dir="ltr">
      <span className="fixed-length-ghost" aria-hidden="true">
        {showMask && (
          <>
            <span className="fixed-length-typed">{value}</span>
            {'_'.repeat(Math.max(0, length - value.length))}
          </>
        )}
      </span>
      <input
        className="field-input"
        value={value}
        onChange={(e) => onChange(e.target.value)}
        onFocus={() => setFocused(true)}
        onBlur={() => setFocused(false)}
        maxLength={length}
        inputMode={numeric ? 'numeric' : undefined}
        placeholder={showMask ? undefined : placeholder}
        disabled={disabled}
        aria-invalid={invalid}
      />
    </span>
  );
}

type Entry = Record<string, unknown>;

async function readRegistry(registry: string): Promise<Entry[]> {
  const res = await call(ApiError, `${REGISTRY_PATH}/${encodeURIComponent(registry)}`, {
    headers: { Accept: 'application/json' },
  });
  return (await res.json()) as Entry[];
}

/**
 * The entries of a cascading select that belong to the parent's choice:
 * those whose `property` equals the chosen parent entry's `match` property.
 * No parent choice (or one the parent registry does not hold): none.
 */
export function childEntries(
  entries: Entry[],
  parentEntries: Entry[],
  parent: SourceParent,
  parentValue: string,
): Entry[] {
  if (!parentValue) return [];
  const chosen = parentEntries.find((e) => String(e[parent.parentValue] ?? '') === parentValue);
  if (!chosen) return [];
  const key = String(chosen[parent.match] ?? '');
  return entries.filter((e) => String(e[parent.property] ?? '') === key);
}

function RegistrySelect({
  field,
  value,
  onChange,
  readOnly,
  placeholder,
  invalid,
  parentValue,
  t,
}: {
  field: Field;
  value: string;
  onChange: (value: InputValue) => void;
  readOnly: boolean;
  placeholder?: string;
  invalid?: boolean;
  parentValue: string;
  t: TFunction;
}) {
  const source = field.source!;
  const parent = source.parent;
  const [entries, setEntries] = useState<Entry[]>([]);
  const [parentEntries, setParentEntries] = useState<Entry[]>([]);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let cancelled = false;
    Promise.all([readRegistry(source.registry), parent ? readRegistry(parent.registry) : []])
      .then(([own, up]) => {
        if (cancelled) return;
        setEntries(own);
        setParentEntries(up);
      })
      .catch((e: unknown) => {
        if (!cancelled) setError(errorReason(t, e));
      });
    return () => {
      cancelled = true;
    };
  }, [source, parent, t]);

  const shownEntries = parent ? childEntries(entries, parentEntries, parent, parentValue) : entries;
  const options = shownEntries.map((entry) => {
    const shown: Entry = { ...entry };
    for (const [prop, format] of Object.entries(source.formats)) {
      shown[prop] = formatted(entry[prop], format, t);
    }
    return {
      value: String(entry[source.value] ?? ''),
      label: t(source.label, interpolation(Object.keys(shown), shown)),
    };
  });
  // One option per value: a registry may list a value under several parents.
  const unique = options.filter((o, i) => options.findIndex((x) => x.value === o.value) === i);
  // A cascading select's stored value outside its list (an older case) still shows.
  if (parent && parentValue && value && !unique.some((o) => o.value === value))
    unique.push({ value, label: value });

  // A cascading select without a parent choice holds nothing: a name left from an earlier case goes.
  const orphan = !!parent && !parentValue && !!value;
  useEffect(() => {
    if (orphan) onChange('');
  }, [orphan, onChange]);

  const only = source.pickSingle && !value && unique.length === 1 ? unique[0].value : '';
  useEffect(() => {
    if (only) onChange(only);
  }, [only, onChange]);

  return (
    <>
      <select
        className={value && !orphan ? 'field-input' : 'field-input field-select-empty'}
        value={orphan ? '' : value}
        onChange={(e) => onChange(e.target.value)}
        disabled={readOnly || (!!parent && !parentValue)}
        aria-invalid={invalid}
      >
        {/* A placeholder, not a choice: shown while empty, not offered in the list. */}
        <option value="" disabled hidden>
          {placeholder ?? ''}
        </option>
        {unique.map((o) => (
          <option key={o.value} value={o.value}>
            {o.label}
          </option>
        ))}
      </select>
      {error && !readOnly && (
        <span className="form-error">{t(source.error, { message: error })}</span>
      )}
    </>
  );
}

function FileField({ field, value, onChange, readOnly, t, message }: InputProps) {
  const file = field.file!;
  return (
    <div className={fieldClass('field', message)}>
      <span className="field-label">
        {t(field.label)}
        <RequiredMark required={fieldRequired(field)} />
      </span>
      <Hint text={field.hint && t(field.hint)} at="above" as="p" />
      <FileUpload
        accept={file.accept}
        maxBytes={file.maxBytes}
        scope="pending"
        category={file.category}
        value={value as UploadValue | null}
        onChange={(v) => onChange(v)}
        disabled={readOnly}
        label={t(file.dropLabel)}
      />
      <Hint text={field.hint && t(field.hint)} at="below" />
      <Message message={message} />
    </div>
  );
}

function ContactsField({ field, value, onChange, readOnly, t, message }: InputProps) {
  const c = field.contacts!;
  const rows: Contact[] = Array.isArray(value) ? (value as Contact[]) : [];
  const update = (index: number, key: keyof Contact, text: string) =>
    onChange(rows.map((row, i) => (i === index ? { ...row, [key]: text } : row)));

  return (
    <fieldset className={fieldClass('field-group', message)}>
      <legend className="field-label">{t(c.legend, { count: rows.length })}</legend>
      <Hint text={field.hint && t(field.hint)} at="above" as="p" />
      {rows.map((row, i) => (
        <div key={i} className="owner-row">
          <input
            className="field-input owner-row-name"
            placeholder={t(c.namePlaceholder)}
            value={row.name}
            onChange={(e) => update(i, 'name', e.target.value)}
            disabled={readOnly}
          />
          <input
            className="field-input owner-row-email"
            type="email"
            placeholder={t(c.emailPlaceholder)}
            value={row.email}
            onChange={(e) => update(i, 'email', e.target.value)}
            disabled={readOnly}
          />
          {!readOnly && (
            <button
              type="button"
              className="btn btn-link"
              onClick={() => onChange(rows.filter((_, j) => j !== i))}
              aria-label={t(c.removeAria, { index: i + 1 })}
            >
              {t('common:actions.remove')}
            </button>
          )}
        </div>
      ))}
      {!readOnly && (
        <div className="form-actions">
          <button
            type="button"
            className="btn"
            onClick={() => onChange([...rows, { name: '', email: '' }])}
          >
            {t(c.add)}
          </button>
        </div>
      )}
      <Hint text={field.hint && t(field.hint)} at="below" />
      <Message message={message} />
    </fieldset>
  );
}

function RadioField({ field, value, onChange, readOnly, t, message }: InputProps) {
  return (
    <fieldset className={fieldClass('field-group', message)}>
      <legend className="field-label">
        {t(field.label)}
        <RequiredMark required={fieldRequired(field)} />
      </legend>
      <Hint text={field.hint && t(field.hint)} at="above" as="p" />
      {field.options!.map((option) => (
        <label key={option.value} className="radio-row">
          <input
            type="radio"
            name={field.name}
            value={option.value}
            checked={value === option.value}
            onChange={() => onChange(option.value)}
            disabled={readOnly}
          />
          <span className="radio-body">
            <span className="radio-label">{t(option.label)}</span>
            {option.hint && <span className="radio-hint">{t(option.hint)}</span>}
          </span>
        </label>
      ))}
      <Hint text={field.hint && t(field.hint)} at="below" />
      <Message message={message} />
    </fieldset>
  );
}

function CheckboxField({ field, value, onChange, readOnly, t, message }: InputProps) {
  return (
    <div className={fieldClass('field field-checkbox', message)}>
      <label className="checkbox-row">
        <input
          type="checkbox"
          checked={value === 'true'}
          onChange={(e) => onChange(e.target.checked ? 'true' : 'false')}
          disabled={readOnly}
          aria-invalid={message ? true : undefined}
        />
        <span className="field-label">
          {t(field.label)}
          <RequiredMark required={fieldRequired(field)} />
        </span>
      </label>
      {field.hint && <span className="field-hint muted">{t(field.hint)}</span>}
      <Message message={message} />
    </div>
  );
}

/**
 * One cell of a `rows` field, per its column type. `labelled` draws the
 * column label above it (a row shown as a tab); otherwise the placeholder
 * (or label) names it.
 */
export function ColumnInput({
  column,
  row,
  rowIndex,
  onChange,
  readOnly,
  labelled,
  t,
  locked = false,
  flagged = false,
}: {
  column: Column;
  row: TableRow;
  rowIndex: number;
  onChange: (text: string) => void;
  readOnly: boolean;
  labelled: boolean;
  t: TFunction;
  /** Filled from another field and not editable (`lockFirst`, 3.5). */
  locked?: boolean;
  /** After a refused check: mark this cell when it is the one missing or wrong. */
  flagged?: boolean;
}) {
  readOnly = readOnly || locked;
  const value = row[column.name] ?? '';
  const name = column.label ? t(column.label) : column.placeholder ? t(column.placeholder) : '';
  const placeholder = column.placeholder ? t(column.placeholder) : undefined;
  let control;
  if (column.type === 'radio') {
    control = (
      <span className="radio-inline" role="radiogroup" aria-label={name}>
        {column.options!.map((o) => (
          <label key={o.value} className="radio-inline-option">
            <input
              type="radio"
              name={`row-${rowIndex}-${column.name}`}
              value={o.value}
              checked={value === o.value}
              onChange={() => onChange(o.value)}
              disabled={readOnly}
            />
            <span>{t(o.label)}</span>
          </label>
        ))}
      </span>
    );
  } else if (column.type === 'select') {
    control = (
      <select
        className={value ? 'field-input' : 'field-input field-select-empty'}
        value={value}
        onChange={(e) => onChange(e.target.value)}
        disabled={readOnly}
        aria-label={labelled ? undefined : name}
      >
        <option value="" disabled hidden>
          {placeholder ?? ''}
        </option>
        {column.options!.map((o) => (
          <option key={o.value} value={o.value}>
            {t(o.label)}
          </option>
        ))}
      </select>
    );
  } else if (column.type === 'date' && dateFormat()) {
    control = (
      <PackDateInput
        value={value}
        onChange={onChange}
        disabled={readOnly}
        label={labelled ? undefined : name}
        className="field-input"
        max={column.notAfterToday ? today() : undefined}
      />
    );
  } else if (column.type === 'text' && column.fixedLength) {
    control = (
      <FixedLengthInput
        length={column.fixedLength}
        value={value}
        onChange={onChange}
        placeholder={placeholder}
        disabled={readOnly}
        numeric={column.format === 'personalCodeEE'}
      />
    );
  } else {
    const typed = column.type === 'number' || column.type === 'date' || column.type === 'time';
    control = (
      <input
        className="field-input"
        type={typed && column.type !== 'number' ? column.type : 'text'}
        inputMode={column.type === 'number' ? (column.decimal ? 'decimal' : 'numeric') : undefined}
        dir={typed ? 'ltr' : undefined}
        max={column.type === 'date' && column.notAfterToday ? today() : undefined}
        placeholder={placeholder}
        value={value}
        onChange={(e) =>
          onChange(
            column.type === 'number'
              ? maskNumber(e.target.value, column.max, !!column.decimal)
              : e.target.value,
          )
        }
        maxLength={column.maxLength}
        disabled={readOnly}
        aria-label={labelled ? undefined : name}
      />
    );
  }
  // A typed value out of its range shows the column's own message at once,
  // under the cell, not only the table's message after submitting.
  const cellMessage =
    !readOnly && column.rangeMessage && value && cellBroken(column, value)
      ? t(column.rangeMessage)
      : undefined;
  const missing = flagged && !readOnly && !column.optional && !value;
  if (!labelled) {
    return (
      <span className="row-cell">
        {control}
        <Message message={cellMessage} />
      </span>
    );
  }
  const label = (
    <span className="field-label">
      {name}
      <RequiredMark required={!column.optional} />
    </span>
  );
  return column.type === 'radio' ? (
    <div className={missing ? 'field row-cell-labelled field-invalid' : 'field row-cell-labelled'}>
      {label}
      {control}
    </div>
  ) : (
    <label
      className={
        cellMessage || missing ? 'field row-cell-labelled field-invalid' : 'field row-cell-labelled'
      }
    >
      {label}
      {control}
      <Message message={cellMessage} />
    </label>
  );
}

function RowsField({ field, value, onChange, readOnly, t, message }: InputProps) {
  const table = field.table!;
  const rows: TableRow[] = Array.isArray(value) ? (value as TableRow[]) : [];
  const empty = (): TableRow => emptyRow(field);
  const update = (index: number, column: string, text: string) =>
    onChange(rows.map((row, i) => (i === index ? { ...row, [column]: text } : row)));
  const remove = (index: number) => {
    const next = rows.filter((_, i) => i !== index);
    while (next.length < table.minRows) next.push(empty());
    onChange(next);
  };
  // A countFrom table follows its count field; nobody adds or removes rows by hand.
  const editable = !readOnly && !table.countFrom;
  const canAdd = editable && (table.maxRows === undefined || rows.length < table.maxRows);

  if (table.display === 'tabs') {
    return (
      <RowTabs
        field={field}
        rows={rows}
        update={update}
        swap={(index: number, a: string, b: string) =>
          onChange(
            rows.map((row, i) =>
              i === index ? { ...row, [a]: row[b] ?? '', [b]: row[a] ?? '' } : row,
            ),
          )
        }
        remove={editable && rows.length > table.minRows ? remove : undefined}
        add={canAdd ? () => onChange([...rows, empty()]) : undefined}
        readOnly={readOnly}
        t={t}
        message={message}
      />
    );
  }

  return (
    <fieldset className={fieldClass('field-group', message)}>
      <legend className={table.legendHidden ? 'sr-only' : 'field-label'}>{t(table.legend)}</legend>
      <Hint text={field.hint && t(field.hint)} at="above" as="p" />
      {rows.map((row, i) => (
        <div key={i} className="board-member-row">
          {table.columns.map((column) =>
            !columnShown(column, row) ? null : column.type === 'text' && !column.fixedLength ? (
              <input
                key={column.name}
                className="field-input"
                placeholder={column.placeholder ? t(column.placeholder) : undefined}
                value={row[column.name] ?? ''}
                onChange={(e) => update(i, column.name, e.target.value)}
                maxLength={column.maxLength}
                disabled={readOnly}
              />
            ) : column.type === 'text' ? (
              <FixedLengthInput
                key={column.name}
                length={column.fixedLength!}
                value={row[column.name] ?? ''}
                onChange={(text) => update(i, column.name, text)}
                placeholder={column.placeholder ? t(column.placeholder) : undefined}
                disabled={readOnly}
                numeric={column.format === 'personalCodeEE'}
              />
            ) : (
              <ColumnInput
                key={column.name}
                column={column}
                row={row}
                rowIndex={i}
                onChange={(text) => update(i, column.name, text)}
                readOnly={readOnly}
                labelled={false}
                t={t}
              />
            ),
          )}
          {editable && rows.length > table.minRows && (
            <button
              type="button"
              className="btn btn-small"
              onClick={() => remove(i)}
              aria-label={t(table.removeAria, { index: i + 1 })}
            >
              ×
            </button>
          )}
        </div>
      ))}
      {canAdd && (
        <div className="form-actions">
          <button
            type="button"
            className="btn btn-small"
            onClick={() => onChange([...rows, empty()])}
          >
            {t(table.add)}
          </button>
        </div>
      )}
      <Hint text={field.hint && t(field.hint)} at="below" />
      <Message message={message} />
    </fieldset>
  );
}

/** A `rows` field shown as one tab per row, each with labelled inputs (3.3). */
function RowTabs({
  field,
  rows,
  update,
  swap,
  remove,
  add,
  readOnly,
  t,
  message,
}: {
  field: Field;
  rows: TableRow[];
  update: (index: number, column: string, text: string) => void;
  swap: (index: number, a: string, b: string) => void;
  remove?: (index: number) => void;
  add?: () => void;
  readOnly: boolean;
  t: TFunction;
  message?: string;
}) {
  const table = field.table!;
  const prefix = `rows-${useId().replace(/:/g, '')}`;
  const [active, setActive] = useState(0);
  const current = Math.min(active, Math.max(rows.length - 1, 0));
  const title = (i: number) => t(table.itemTitle!, { index: i + 1 });
  // One row of a `singleRowPlain` table (3.5): no item title, no hint.
  const plain = !!table.singleRowPlain && rows.length === 1;
  const cell = (row: TableRow, i: number, column: Column) => (
    <ColumnInput
      key={column.name}
      column={column}
      row={row}
      rowIndex={i}
      onChange={(text) => update(i, column.name, text)}
      readOnly={readOnly}
      locked={i === 0 && !!column.lockFirst}
      flagged={!!message}
      labelled
      t={t}
    />
  );
  // After a refused check, open the first row with a missing or wrong value.
  useEffect(() => {
    if (!message) return;
    const first = rows.findIndex((row) =>
      table.columns.some(
        (c) =>
          columnShown(c, row) &&
          ((!c.optional && !row[c.name]) || (!!row[c.name] && cellBroken(c, row[c.name]))),
      ),
    );
    if (first >= 0) setActive(first);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [message]);
  const byName = new Map(table.columns.map((c) => [c.name, c]));
  const body = (row: TableRow, i: number) => {
    const shownColumns = table.columns.filter((column) => columnShown(column, row));
    if (!table.lines) {
      return <div className="row-tab-grid">{shownColumns.map((c) => cell(row, i, c))}</div>;
    }
    return table.lines.map((line) => {
      const shownLine = line.filter((n) => columnShown(byName.get(n)!, row));
      if (shownLine.length === 0) return null;
      const pair = table.swap?.columns;
      const swapHere =
        !!pair && !readOnly && shownLine.includes(pair[0]) && shownLine.includes(pair[1]);
      return (
        <div
          key={line.join('-')}
          className={swapHere ? 'row-tab-line row-tab-line-swap' : 'row-tab-line'}
          style={{ gridTemplateColumns: `repeat(${line.length}, minmax(0, 1fr))` }}
        >
          {shownLine.map((n) => (
            <div key={n} className="row-tab-line-cell">
              {cell(row, i, byName.get(n)!)}
              {swapHere && n === pair[0] && (
                <button
                  type="button"
                  className="btn-swap"
                  onClick={() => swap(i, pair[0], pair[1])}
                  aria-label={t(table.swap!.label)}
                  title={t(table.swap!.label)}
                >
                  <span aria-hidden="true">⇄</span>
                </button>
              )}
            </div>
          ))}
        </div>
      );
    });
  };
  return (
    <fieldset
      className={message ? 'field-group row-tabs row-tabs-flagged' : 'field-group row-tabs'}
    >
      <legend className={table.legendHidden ? 'sr-only' : 'field-label'}>
        {t(table.legend, { count: rows.length })}
      </legend>
      <Hint text={field.hint && !plain ? t(field.hint) : undefined} at="above" as="p" />
      {rows.length > 1 && (
        <TabList
          items={rows.map((_, i) => ({ id: String(i), label: title(i) }))}
          active={String(current)}
          onSelect={(id) => setActive(Number(id))}
          label={t(table.legend, { count: rows.length })}
          prefix={prefix}
          className="form-tabs form-tabs-inner"
        />
      )}
      {rows.map((row, i) => {
        const ids = tabIds(prefix, String(i));
        return (
          <div
            key={i}
            role={rows.length > 1 ? 'tabpanel' : 'group'}
            id={ids.panel}
            aria-labelledby={rows.length > 1 ? ids.tab : undefined}
            aria-label={rows.length > 1 ? undefined : title(i)}
            hidden={i !== current}
            className="tab-panel row-tab-panel"
          >
            {!plain && <h4 className="row-tab-title">{title(i)}</h4>}
            {table.rowNotices
              ?.filter((n) => evaluate(n.when, { inputs: {}, data: {}, row }))
              .map((n) => (
                <div
                  key={n.text}
                  className={`form-notice form-notice-${n.tone} row-tab-notice`}
                  role="status"
                >
                  {t(n.text)}
                </div>
              ))}
            {body(row, i)}
            {rows.length > 1 && i < rows.length - 1 && (
              <button
                type="button"
                className="btn btn-small row-tab-next"
                onClick={() => setActive(i + 1)}
                aria-label={title(i + 1)}
                title={title(i + 1)}
              >
                <span aria-hidden="true">›</span>
              </button>
            )}
            {remove && (
              <button
                type="button"
                className="btn btn-small"
                onClick={() => {
                  remove(i);
                  setActive(Math.max(0, i - 1));
                }}
                aria-label={t(table.removeAria, { index: i + 1 })}
              >
                {t('common:actions.remove')}
              </button>
            )}
          </div>
        );
      })}
      {add && (
        <div className="form-actions">
          <button
            type="button"
            className="btn btn-small"
            onClick={() => {
              add();
              setActive(rows.length);
            }}
          >
            {t(table.add)}
          </button>
        </div>
      )}
      <Hint text={field.hint && !plain ? t(field.hint) : undefined} at="below" />
      <Message message={message} />
    </fieldset>
  );
}
