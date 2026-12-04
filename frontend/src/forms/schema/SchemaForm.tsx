import { useCallback, useEffect, useId, useRef, useState } from 'react';
import { ChevronLeft, ChevronRight } from 'lucide-react';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import type { FormProps } from '../types';
import {
  sectionTitle,
  activeSource,
  fieldLabel,
  fieldShown,
  holds,
  sectionShown,
  interpolation,
  InvalidDefinition,
  isResubmission,
  listEntries,
  parseDefinition,
  present,
  revealedFields,
  shown,
  summaryPresent,
  type Action,
  type Format,
  type FormDefinition,
  type Field,
  type Notice,
  type Section,
  type SummaryItem,
} from './definition';
import { FieldInput, formatted, HintsBelow, MarkRequired } from './fields';
import {
  applyChange,
  draftVariables,
  completion,
  initialInputs,
  sectionErrors,
  type FieldError,
  type InputValue,
  type Inputs,
} from './values';
import PrintDocumentView from './PrintDocument';
import { TabList, tabIds } from './tabs';
import { packDate } from '../../i18n/dateFormat';
import { saveTaskDraft, type CamundaVariables } from '../../api/camundaClient';

/** Interpolation values with the pack's date format on ISO dates. */
function datedValues(values: Record<string, string>): Record<string, string> {
  return Object.fromEntries(Object.entries(values).map(([k, v]) => [k, packDate(v)]));
}

/** Where the service pack's form definitions are served (nginx in the image, Vite in dev). */
export const DEFINITIONS_PATH = '/content/forms';

type Loaded =
  | { state: 'loading' }
  | { state: 'missing' }
  | { state: 'invalid' }
  | { state: 'ready'; definition: FormDefinition };

/**
 * Draws any task form from its JSON definition (format v1, `definition.ts`)
 * instead of form-specific React code, so a service pack holds data only.
 * Uses the same class contract as the generated TSX forms (`form`, `field`,
 * `field-input`, `summary`, `btn`, `form-error`), so it looks the same.
 *
 * An action whose fields are revealed by it (for example "Send back…" with a
 * reason) works in two steps: the first press shows the fields and a confirm
 * and a cancel button; the confirm completes the task. Inputs are checked
 * before completing (`values.ts`), and the engine checks the values again.
 */
export default function SchemaForm({
  formId,
  task,
  data,
  onComplete,
  submitting,
  readOnly = false,
}: FormProps & { formId: string }) {
  const [loaded, setLoaded] = useState<Loaded>({ state: 'loading' });

  useEffect(() => {
    let cancelled = false;
    fetch(`${DEFINITIONS_PATH}/${encodeURIComponent(formId)}.json`, {
      headers: { Accept: 'application/json' },
    })
      .then(async (res) => {
        if (cancelled) return;
        if (!res.ok) {
          setLoaded({ state: 'missing' });
          return;
        }
        const definition = parseDefinition(await res.json(), formId);
        if (!cancelled) setLoaded({ state: 'ready', definition });
      })
      .catch((e: unknown) => {
        if (cancelled) return;
        if (e instanceof InvalidDefinition) console.warn('Invalid form definition', formId, e);
        setLoaded(e instanceof InvalidDefinition ? { state: 'invalid' } : { state: 'missing' });
      });
    return () => {
      cancelled = true;
    };
  }, [formId]);

  if (loaded.state !== 'ready') {
    return <DefinitionStatus formId={formId} loaded={loaded} />;
  }
  return (
    <DefinedForm
      definition={loaded.definition}
      taskId={task?.id}
      data={data}
      onComplete={onComplete}
      submitting={submitting}
      readOnly={readOnly}
    />
  );
}

function DefinitionStatus({ formId, loaded }: { formId: string; loaded: Loaded }) {
  const { t } = useTranslation('common');
  if (loaded.state === 'loading') return <p className="muted">{t('schemaForm.loading')}</p>;
  if (loaded.state === 'invalid') {
    return <p className="form-error">{t('schemaForm.invalid', { formId })}</p>;
  }
  return <p className="form-error">{t('schemaForm.missing', { formId })}</p>;
}

/** How long the form waits after a change before saving the draft. */
const DRAFT_DELAY_MS = 1500;

function DefinedForm({
  definition,
  taskId,
  data,
  onComplete,
  submitting,
  readOnly,
}: Omit<FormProps, 'task'> & {
  definition: FormDefinition;
  taskId?: string;
  readOnly: boolean;
}) {
  const { t } = useTranslation([definition.i18n, 'common']);
  const [inputs, setInputs] = useState<Inputs>(() =>
    initialInputs(definition, data, (key) => t(key)),
  );
  const [pending, setPending] = useState<string | null>(null);
  const [errors, setErrors] = useState<FieldError[]>([]);
  // The check that produced the shown errors, rerun when an input changes.
  const recheck = useRef<((current: Inputs) => FieldError[]) | null>(null);
  const [activeTab, setActiveTab] = useState<string>(definition.layout?.sections[0].id ?? '');
  const prefix = `form-${useId().replace(/:/g, '')}`;
  const resubmission = isResubmission(definition, data, readOnly);
  const layout = definition.layout;
  const state = { inputs, data };
  const sections = layout ? layout.sections.filter((s) => sectionShown(s, state)) : [];
  const sectionOf = (field: string) => sections.find((s) => s.fields.includes(field));
  // A tab that a change hid is left for the first one still shown.
  const currentTab = sections.some((s) => s.id === activeTab) ? activeTab : (sections[0]?.id ?? '');

  const formRef = useRef<HTMLDivElement>(null);

  // With actionsWhenComplete the closing actions wait until the first
  // completing action would accept the form (the same checks as on submit).
  const completing = definition.actions.find((a) => a.kind !== 'print');
  const actionsReady =
    !definition.actionsWhenComplete ||
    !completing ||
    !('errors' in completion(definition, completing, inputs, data));

  /**
   * A print action: the browser's print view of this form only (forms.css,
   * @media print), or of the definition's print document when it has one.
   */
  function print() {
    if (definition.printDocument) {
      // The document alone, at the top of the body, on portrait A4 with no
      // browser header or footer: a copy outside the app's layout prints on
      // as few pages as it needs.
      const source = formRef.current?.querySelector('.print-document');
      if (!source) return;
      const rootEl = document.createElement('div');
      rootEl.className = 'print-root';
      rootEl.appendChild(source.cloneNode(true));
      const page = document.createElement('style');
      page.textContent = '@page { size: A4 portrait; margin: 0; }';
      document.head.appendChild(page);
      document.body.appendChild(rootEl);
      const done = () => {
        document.body.classList.remove('printing-document');
        rootEl.remove();
        page.remove();
        window.removeEventListener('afterprint', done);
      };
      document.body.classList.add('printing-document');
      window.addEventListener('afterprint', done);
      window.print();
      return;
    }
    const target = formRef.current;
    if (!target) return;
    const done = () => {
      document.body.classList.remove('printing-form');
      target.classList.remove('print-target');
      window.removeEventListener('afterprint', done);
    };
    document.body.classList.add('printing-form');
    target.classList.add('print-target');
    window.addEventListener('afterprint', done);
    window.print();
  }

  function showMissing(action: Action) {
    const result = completion(definition, action, inputs, data);
    if (!('errors' in result)) return;
    recheck.current = (current) => {
      const again = completion(definition, action, current, data);
      return 'errors' in again ? again.errors : [];
    };
    setErrors(result.errors);
    // The first tab, in the form's order, that holds a missing or wrong value.
    const holding = new Set(result.errors.map((e) => sectionOf(e.field)?.id));
    const first = sections.find((sec) => holding.has(sec.id));
    if (layout?.type === 'tabs' && first) setActiveTab(first.id);
  }

  function run(action: Action) {
    if (action.kind === 'print') {
      print();
      return;
    }
    setErrors([]);
    if (pending !== action.id && revealedFields(definition, action.id).length > 0) {
      setPending(action.id);
      return;
    }
    const result = completion(definition, action, inputs, data);
    if ('errors' in result) {
      recheck.current = (current) => {
        const again = completion(definition, action, current, data);
        return 'errors' in again ? again.errors : [];
      };
      setErrors(result.errors);
      // Show the first tab holding a refused field.
      const first = result.errors.map((e) => sectionOf(e.field)).find(Boolean);
      if (layout?.type === 'tabs' && first) setActiveTab(first.id);
      return;
    }
    finishing.current = true;
    return Promise.resolve(onComplete(result.variables)).catch((e: unknown) => {
      finishing.current = false;
      throw e;
    });
  }

  /** "Next": check the current tab only, then move on. */
  function step(by: number) {
    const index = sections.findIndex((s) => s.id === currentTab);
    if (by > 0 && !readOnly) {
      const found = sectionErrors(definition, currentTab, inputs, data);
      recheck.current = (current) => sectionErrors(definition, currentTab, current, data);
      setErrors(found);
      if (found.length > 0) return;
    } else {
      setErrors([]);
    }
    const next = sections[index + by];
    if (next) setActiveTab(next.id);
  }

  // The entries are saved as a task draft shortly after each change, and at once when the
  // user leaves the form or the tab, so nothing typed is lost.
  const savedDraft = useRef<string | null>(null);
  // A save after completion would post to a task that is finishing or already gone.
  const finishing = useRef(false);
  const latestDraft = useRef<{ variables: CamundaVariables; body: string } | null>(null);
  const [draftFailed, setDraftFailed] = useState(false);

  const saveDraftNow = useCallback(() => {
    const draft = latestDraft.current;
    if (!taskId || !draft || finishing.current || draft.body === savedDraft.current) return;
    savedDraft.current = draft.body;
    saveTaskDraft(taskId, draft.variables).then(
      () => setDraftFailed(false),
      () => {
        if (savedDraft.current === draft.body) savedDraft.current = null;
        setDraftFailed(true);
      },
    );
  }, [taskId]);

  useEffect(() => {
    if (readOnly || !taskId) return;
    const variables = draftVariables(definition, inputs, data);
    const body = JSON.stringify(variables);
    latestDraft.current = { variables, body };
    if (savedDraft.current === null) {
      savedDraft.current = body;
      return;
    }
    if (body === savedDraft.current) return;
    const timer = window.setTimeout(saveDraftNow, DRAFT_DELAY_MS);
    return () => window.clearTimeout(timer);
  }, [readOnly, taskId, definition, inputs, data, saveDraftNow]);

  useEffect(() => {
    if (readOnly || !taskId) return;
    const hidden = () => {
      if (document.visibilityState === 'hidden') saveDraftNow();
    };
    document.addEventListener('visibilitychange', hidden);
    window.addEventListener('pagehide', saveDraftNow);
    return () => {
      document.removeEventListener('visibilitychange', hidden);
      window.removeEventListener('pagehide', saveDraftNow);
      saveDraftNow();
    };
  }, [readOnly, taskId, saveDraftNow]);

  // A change elsewhere can settle an error (a hidden field, a rule that no longer applies).
  useEffect(() => {
    const check = recheck.current;
    if (!check) return;
    const still = check(inputs);
    setErrors((prev) =>
      prev.filter((e) => still.some((x) => x.field === e.field && x.key === e.key)),
    );
  }, [inputs]);

  const messageFor = (field: string): string | undefined => {
    const e = errors.find((x) => x.field === field);
    return e ? t(e.key, e.values) : undefined;
  };
  // Two fields can break the same rule (first and last name share one message): list it once.
  const summaryMessages = [...new Set(errors.map((e) => t(e.key, e.values)))];

  const visibleFields = definition.fields.filter(
    (f) => (!f.revealedBy || (!readOnly && pending === f.revealedBy)) && fieldShown(f, state),
  );
  const renderField = (f: Field) => (
    <FieldInput
      key={f.name}
      field={
        f.labelWhen || f.sourceWhen
          ? { ...f, label: fieldLabel(f, state), source: activeSource(f, state) }
          : f
      }
      value={inputs[f.name] ?? null}
      data={data}
      onChange={(value: InputValue) => {
        setInputs((prev) => applyChange(definition, prev, f.name, value));
        // The user is fixing this field: drop its mark, keep the others.
        setErrors((prev) => prev.filter((e) => e.field !== f.name));
      }}
      message={messageFor(f.name)}
      locked={f.disabledWhen ? holds(f.disabledWhen, state) : false}
      parentValue={f.source?.parent ? String(inputs[f.source.parent.field] ?? '') : undefined}
      readOnly={readOnly}
      autoFocus={pending !== null && pending === f.revealedBy}
      t={t}
    />
  );
  const fieldsOf = (section: Section) => {
    const shownHere = visibleFields.filter((f) => section.fields.includes(f.name));
    if (!section.lines) return shownHere.map(renderField);
    // Column layout: each line's shown fields side by side, equal widths.
    return section.lines.map((line) => {
      const cells = shownHere.filter((f) => line.includes(f.name));
      if (cells.length === 0) return null;
      if (cells.length === 1) return renderField(cells[0]);
      return (
        <div
          key={line.join('-')}
          className="form-line"
          style={{ gridTemplateColumns: `repeat(${cells.length}, minmax(0, 1fr))` }}
        >
          {cells.map((f) => (
            <div key={f.name} className="form-line-cell">
              {renderField(f)}
            </div>
          ))}
        </div>
      );
    });
  };
  const invalidTab = (section: Section) => errors.some((e) => section.fields.includes(e.field));
  const tabIndex = sections.findIndex((s) => s.id === currentTab);
  const introKey = readOnly
    ? definition.intro.readOnly
    : resubmission && definition.intro.resubmission
      ? definition.intro.resubmission
      : definition.intro.edit;

  const noticesAt = (afterActions: boolean) =>
    definition.notices
      .filter(
        (n) =>
          (n.placement === 'afterActions') === afterActions &&
          shown(n.show, readOnly) &&
          (n.text !== undefined || present(data[n.variable ?? ''])) &&
          holds(n.when, state),
      )
      .map((n, i) => (
        <NoticeLine key={`${i}-${n.variable ?? n.text}`} notice={n} data={data} t={t} />
      ));

  return (
    <MarkRequired.Provider value={!!definition.markRequired && !readOnly}>
      <HintsBelow.Provider value={definition.hints === 'below'}>
        <div
          className={definition.noticeStyle === 'text' ? 'form form-notices-text' : 'form'}
          ref={formRef}
        >
          {definition.printDocument && (
            <PrintDocumentView
              doc={definition.printDocument}
              fields={definition.fields}
              values={{ ...data, ...inputs }}
              t={t}
            />
          )}
          {resubmission && definition.banner && present(data[definition.banner.variable]) && (
            <div className="form-banner form-banner-warn">
              <strong>{t(definition.banner.title)}</strong>
              <p className="form-banner-body">{String(data[definition.banner.variable])}</p>
            </div>
          )}

          <p className="form-intro">{t(introKey)}</p>

          {definition.summary.length > 0 && (
            <dl className="summary">
              {definition.summary
                .filter(
                  (s) =>
                    shown(s.show, readOnly) &&
                    (s.show === 'always' || summaryPresent(s, data)) &&
                    holds(s.when, state),
                )
                .map((s) => (
                  <div className="summary-row" key={s.variable + s.label}>
                    <dt>{t(s.label)}</dt>
                    <dd className={decisionClass(s.format, data[s.variable])}>
                      <SummaryValue item={s} data={data} t={t} />
                    </dd>
                  </div>
                ))}
            </dl>
          )}

          {!layout && visibleFields.map(renderField)}

          {layout?.type === 'sections' &&
            sections.map((section) => (
              <section
                key={section.id}
                className="form-section"
                aria-labelledby={tabIds(prefix, section.id).tab}
              >
                <h3 className="form-section-title" id={tabIds(prefix, section.id).tab}>
                  {t(sectionTitle(section, state))}
                </h3>
                {fieldsOf(section)}
              </section>
            ))}

          {layout?.type === 'tabs' && sections.length > 0 && (
            <>
              <TabList
                items={sections.map((s) => ({
                  id: s.id,
                  label: t(sectionTitle(s, state)),
                  invalid: invalidTab(s),
                }))}
                active={currentTab}
                onSelect={(id) => setActiveTab(id)}
                label={t('common:schemaForm.sectionsLabel')}
                prefix={prefix}
              />
              {sections.map((section) => (
                <div
                  key={section.id}
                  role="tabpanel"
                  id={tabIds(prefix, section.id).panel}
                  aria-labelledby={tabIds(prefix, section.id).tab}
                  hidden={section.id !== currentTab}
                  className="tab-panel"
                >
                  <h3 className="form-section-title tab-panel-title">
                    {t(sectionTitle(section, state))}
                  </h3>
                  {fieldsOf(section)}
                </div>
              ))}
              <div className="form-steps">
                {tabIndex > 0 && (
                  <button type="button" className="btn btn-step" onClick={() => step(-1)}>
                    <ChevronLeft size={16} aria-hidden="true" />
                    {t('common:schemaForm.previous')}
                  </button>
                )}
                {tabIndex < sections.length - 1 && (
                  <button
                    type="button"
                    className="btn btn-step form-step-next"
                    onClick={() => step(1)}
                  >
                    {t('common:schemaForm.next')}
                    <ChevronRight size={16} aria-hidden="true" />
                  </button>
                )}
              </div>
            </>
          )}

          {layout && visibleFields.filter((f) => f.revealedBy).map(renderField)}

          {noticesAt(false)}

          {draftFailed && <p className="form-error">{t('common:schemaForm.draftFailed')}</p>}

          {errors.length > 0 && (
            <div className="form-error" role="alert">
              {t('common:schemaForm.errorSummary', { count: errors.length })}
              <ul className="form-error-list">
                {summaryMessages.map((message) => (
                  <li key={message}>{message}</li>
                ))}
              </ul>
            </div>
          )}

          {readOnly && definition.actions.some((a) => a.kind === 'print') && (
            <div className="form-actions">
              {definition.actions
                .filter((a) => a.kind === 'print')
                .map((a) => (
                  <button
                    key={a.id}
                    type="button"
                    className={buttonClass(a)}
                    onClick={() => run(a)}
                  >
                    {t(a.label)}
                  </button>
                ))}
            </div>
          )}

          {!readOnly && (actionsReady || (definition.actionsWhenComplete && completing)) && (
            <div
              className={
                definition.actionsWhenComplete
                  ? `${actionsReady ? 'form-actions form-actions-end ' : ''}form-status-row`
                  : 'form-actions form-actions-end'
              }
            >
              {definition.actionsWhenComplete && (
                <p
                  className={actionsReady ? 'form-status form-status-ready' : 'form-status'}
                  role="status"
                >
                  {actionsReady
                    ? t(definition.completeness?.complete ?? 'common:schemaForm.formComplete')
                    : t(definition.completeness?.incomplete ?? 'common:schemaForm.formIncomplete')}
                </p>
              )}
              {!actionsReady && completing && (
                // Runs the completing action's checks without completing: marks the
                // missing fields and opens the first tab holding one.
                <button
                  type="button"
                  className="btn btn-primary"
                  onClick={() => showMissing(completing)}
                >
                  {t('common:schemaForm.showMissing')}
                </button>
              )}
              {actionsReady &&
                (pending === null
                  ? definition.actions.map((a) => (
                      <button
                        key={a.id}
                        type="button"
                        className={buttonClass(a)}
                        disabled={submitting}
                        onClick={() => run(a)}
                      >
                        {submitting && a.kind !== 'print'
                          ? t(a.workingLabel)
                          : t(resubmission && a.resubmitLabel ? a.resubmitLabel : a.label)}
                      </button>
                    ))
                  : definition.actions
                      .filter((a) => a.id === pending)
                      .map((a) => (
                        <span key={a.id} className="form-actions">
                          <button
                            type="button"
                            className={buttonClass(a)}
                            disabled={submitting}
                            onClick={() => run(a)}
                          >
                            {submitting ? t(a.workingLabel) : t(a.confirmLabel ?? a.label)}
                          </button>
                          <button
                            type="button"
                            className="btn"
                            disabled={submitting}
                            onClick={() => {
                              setPending(null);
                              setErrors([]);
                            }}
                          >
                            {t('common:actions.cancel')}
                          </button>
                        </span>
                      )))}
            </div>
          )}

          {noticesAt(true)}
        </div>
      </HintsBelow.Provider>
    </MarkRequired.Provider>
  );
}

/**
 * A notice: a label with a variable's value, or a static text. Without a tone
 * it is the muted hint line it has always been; with one, an info or warning box.
 */
function NoticeLine({
  notice,
  data,
  t,
}: {
  notice: Notice;
  data: Record<string, unknown>;
  t: TFunction;
}) {
  const body =
    notice.variable !== undefined ? (
      <>
        {t(notice.label ?? '')} <em>{String(data[notice.variable])}</em>
      </>
    ) : (
      <>
        {notice.label && <strong>{t(notice.label)} </strong>}
        {t(notice.text ?? '')}
      </>
    );
  if (!notice.tone) return <p className="muted">{body}</p>;
  return (
    <div
      className={`form-notice form-notice-${notice.tone}`}
      role={notice.tone === 'warning' || notice.tone === 'danger' ? 'alert' : 'status'}
    >
      {body}
    </div>
  );
}

/** The value cell of a summary row, per its kind. */
function SummaryValue({
  item,
  data,
  t,
}: {
  item: SummaryItem;
  data: Record<string, unknown>;
  t: TFunction;
}) {
  if (item.template) {
    return <>{t(item.template.key, datedValues(interpolation(item.template.variables, data)))}</>;
  }
  const value = data[item.variable];
  if (item.options) {
    const key = typeof value === 'string' ? item.options[value] : undefined;
    return <>{key ? t(key) : present(value) ? String(value) : '—'}</>;
  }
  if (item.item) {
    const entries = listEntries(value);
    if (entries.length === 0) return <>—</>;
    const itemKey = item.item;
    // Coded properties (a sex, a status) read as their text in this language.
    const coded = (entry: Record<string, unknown>) => {
      if (!item.itemOptions) return entry;
      const out: Record<string, unknown> = { ...entry };
      for (const [prop, map] of Object.entries(item.itemOptions)) {
        const key = typeof entry[prop] === 'string' ? map[entry[prop]] : undefined;
        if (key) out[prop] = t(key);
      }
      return out;
    };
    return (
      <ul className={item.listStyle === 'plain' ? 'board-list board-list-plain' : 'board-list'}>
        {entries.map((entry, i) => (
          <li key={i}>
            {t(itemKey, datedValues(interpolation(Object.keys(entry), coded(entry))))}
          </li>
        ))}
      </ul>
    );
  }
  return <>{formatted(value, item.format, t)}</>;
}

function buttonClass(action: Action): string {
  return action.style === 'primary'
    ? 'btn btn-primary'
    : action.style === 'danger'
      ? 'btn btn-danger'
      : 'btn';
}

function decisionClass(format: Format, value: unknown): string | undefined {
  if (format !== 'decision' || !present(value)) return undefined;
  return value === 'approve' ? 'decision-approve' : 'decision-reject';
}
