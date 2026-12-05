import type { TFunction } from 'i18next';
import { listEntries, type Field, type PrintCell, type PrintDocument } from './definition';

/** `YYYY-MM-DD` as `dd/mm/yyyy`, the way a signed paper form writes dates. */
function paperDate(value: string): string {
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(value);
  return m ? `${m[3]}/${m[2]}/${m[1]}` : value;
}

function todayIso(): string {
  const d = new Date();
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
}

/** A value as printed: a radio's option label, a date as dd/mm/yyyy, otherwise the text. */
export function printedValue(field: Field | undefined, value: unknown, t: TFunction): string {
  if (value === null || value === undefined) return '';
  const text = String(value).trim();
  if (!text) return '';
  const option = field?.options?.find((o) => o.value === text);
  if (option) return t(option.label);
  return paperDate(text);
}

function Choices({
  options,
  chosen,
  t,
}: {
  options: { value: string; label: string }[];
  chosen: string;
  t: TFunction;
}) {
  const picked = options.find((o) => o.value === chosen);
  // Only the answer given; with none yet, every option as a box to tick by hand.
  if (picked) return <strong className="pd-picked">{t(picked.label)}</strong>;
  return (
    <span className="pd-choices">
      {options.map((o) => (
        <span key={o.value} className="pd-choice">
          ☐ {t(o.label)}
        </span>
      ))}
    </span>
  );
}

/**
 * The definition's print document, filled with the form's current,
 * unsaved values (falling back to the case's variables): hidden on screen and
 * printed instead of the form by the print action, in the current language.
 */
export default function PrintDocumentView({
  doc,
  fields,
  values,
  t,
}: {
  doc: PrintDocument;
  fields: Field[];
  values: Record<string, unknown>;
  t: TFunction;
}) {
  const byName = new Map(fields.map((f) => [f.name, f]));
  const str = (name: string) =>
    values[name] === undefined || values[name] === null ? '' : String(values[name]);

  function cell(c: PrintCell, key: number) {
    const style = {
      gridColumn: `span ${c.span}`,
      ...(c.rowSpan ? { gridRow: `span ${c.rowSpan}` } : {}),
    };
    switch (c.kind) {
      case 'value':
        return (
          <div key={key} className="pd-cell" style={style}>
            <div className="pd-value">
              {printedValue(byName.get(c.name), values[c.name], t) || ' '}
            </div>
            {c.caption && <div className="pd-caption">{t(c.caption)}</div>}
          </div>
        );
      case 'choice':
        return (
          <div key={key} className="pd-cell" style={style}>
            <div className="pd-value pd-choice-line">
              {c.lead && <strong>{t(c.lead)} </strong>}
              <Choices options={c.options} chosen={str(c.name)} t={t} />
            </div>
            {c.caption && <div className="pd-caption">{t(c.caption)}</div>}
          </div>
        );
      case 'text':
        return (
          <p key={key} className="pd-text" style={style}>
            {t(c.text)}
          </p>
        );
      case 'signature':
        return (
          <div key={key} className="pd-cell pd-signature" style={style}>
            <div className="pd-line" />
            <div className="pd-caption">{t(c.caption)}</div>
          </div>
        );
      case 'stamp':
        return (
          <div key={key} className="pd-cell pd-stamp" style={style}>
            <div className="pd-stamp-box" />
            <div className="pd-caption">{t(c.caption)}</div>
          </div>
        );
      case 'today':
        return (
          <div key={key} className="pd-cell" style={style}>
            <div className="pd-value">{paperDate(todayIso())}</div>
            <div className="pd-caption">{t(c.caption)}</div>
          </div>
        );
      case 'table': {
        const rows = listEntries(values[c.name]);
        return (
          <table key={key} className="pd-table" style={style}>
            <thead>
              <tr>
                {c.numbered && <th />}
                {c.columns.map((col) => (
                  <th key={col.column}>{t(col.caption)}</th>
                ))}
              </tr>
            </thead>
            <tbody>
              {rows.map((row, i) => (
                <tr key={i}>
                  {c.numbered && <td className="pd-order">{i + 1}</td>}
                  {c.columns.map((col) => (
                    <td key={col.column}>
                      {col.options ? (
                        <Choices
                          options={col.options}
                          chosen={String(row[col.column] ?? '')}
                          t={t}
                        />
                      ) : (
                        <strong>{paperDate(String(row[col.column] ?? ''))}</strong>
                      )}
                    </td>
                  ))}
                </tr>
              ))}
            </tbody>
          </table>
        );
      }
    }
  }

  return (
    <div className="print-document" aria-hidden="true">
      <header className="pd-header">
        <div className="pd-top">
          <div className="pd-top-left">
            {doc.header.logoLeft && <img src={`/content/images/${doc.header.logoLeft}`} alt="" />}
          </div>
          <div className="pd-top-center">
            {doc.header.logoCenter && (
              <img src={`/content/images/${doc.header.logoCenter}`} alt="" />
            )}
          </div>
          <div className="pd-top-right">{doc.header.mark && t(doc.header.mark)}</div>
        </div>
        {doc.header.lines.map((k, i) => (
          <div key={i} className="pd-issuer">
            {t(k)}
          </div>
        ))}
        <h1 className="pd-title">{t(doc.header.title)}</h1>
        {doc.header.subtitle && <div className="pd-subtitle">{t(doc.header.subtitle)}</div>}
        {doc.header.legal && <div className="pd-legal">{t(doc.header.legal)}</div>}
        {doc.header.note && (
          <p className="pd-note">{t(doc.header.note, { caseNumber: str('caseNumber') || '—' })}</p>
        )}
      </header>
      {doc.sections.map((sec, i) => (
        <section key={i} className="pd-section">
          <h2 className="pd-section-title">
            {i + 1}. {t(sec.title)}
            {sec.hint && <span className="pd-hint"> {t(sec.hint)}</span>}
          </h2>
          {sec.rows.map((row, j) => (
            <div key={j} className={row.label ? 'pd-row pd-row-labelled' : 'pd-row'}>
              {row.label && <div className="pd-row-label">{t(row.label)}</div>}
              <div className="pd-grid">{row.cells.map((c, k) => cell(c, k))}</div>
            </div>
          ))}
        </section>
      ))}
      {doc.footer.map((k, i) => (
        <p key={i} className="pd-footer">
          {t(k)}
        </p>
      ))}
    </div>
  );
}
