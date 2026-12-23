import { useCallback, useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ArrowRight, CreditCard, Hourglass, UserRound } from 'lucide-react';
import { useNavigate } from 'react-router';
import { getPaymentLink } from '../api/paymentLinkApi';
import { failureText, type Failure } from '../i18n/errorText';
import { formatDateTime } from '../i18n/format';
import { translateBackendName } from '../i18n/backendNames';
import { getServiceModel } from '../api/tasksApi';
import { getCaseHistory, type CaseStep } from '../api/caseHistoryApi';
import { nextSteps, flowGraph, type FlowNode } from '../api/bpmn';
import { useAuth } from '../auth/AuthProvider';
import { isUnlinkedOwner } from '../pages/worklistCase';
import { PAYMENT_ACTIVITY_ID } from '../pages/caseTarget';
import { useNewest } from '../notifications/useNewest';

/**
 * "Case progress" card — the answer to "where is my case right now and how
 * did it get there?" without opening Cockpit.
 *
 * Renders the backend's record of the case as a horizontal stepper:
 *
 *   - completed steps (who did them and when; review steps carry an
 *     approved / sent-back chip from the step's outcome),
 *   - the open step (pulsing marker; a "Pay state fee" call-to-action when it
 *     is the payment wait state),
 *   - the expected next steps, walked forward through the BPMN
 *     sequence-flow graph (one likely path — branching gateways are
 *     resolved heuristically, see bpmn.ts nextSteps).
 *
 * Shared by both roles: the applicant's case views (PartA) and the
 * civil-servant worklist detail (PartB) embed the same component.
 */
export interface ProcessTimelineProps {
  processInstanceId: string;
  /** Bump to read the case again, keeping what is shown meanwhile. */
  refreshKey?: number;
}

/**
 * Who does the work in a step: a person (user step) or an outside party the
 * case waits for (wait steps such as the payment callback or a co-owner's
 * consent).
 */
type StepKind = 'human' | 'external';

const KIND_BY_STEP: Record<CaseStep['kind'], StepKind> = { user: 'human', wait: 'external' };

const KIND_ICONS = { human: UserRound, external: Hourglass } as const;

/** BPMN localName to step kind, for the upcoming steps that come from the model. */
const KIND_BY_MODEL_TYPE: Record<string, StepKind> = {
  userTask: 'human',
  receiveTask: 'external',
};

interface TimelineRow {
  key: string;
  taskKey: string;
  name: string;
  kind: StepKind;
  /** Consecutive steps of the same task collapsed (one wait per co-owner). */
  count: number;
  open: boolean;
  canceled: boolean;
  assignee: string | null;
  startTime: string;
  endTime: string | null;
  /** "approve" | "sendback" for completed review steps. */
  decision: string | null;
}

interface LoadedState {
  rows: TimelineRow[];
  upcoming: FlowNode[];
  paymentDue: boolean;
}

function buildRows(steps: CaseStep[]): TimelineRow[] {
  const rows: TimelineRow[] = [];
  for (const step of [...steps].sort((a, b) => a.position - b.position)) {
    const open = step.status === 'open';
    const last = rows[rows.length - 1];
    if (last && last.taskKey === step.taskKey) {
      last.count += 1;
      last.open = last.open || open;
      last.canceled = last.canceled && step.status === 'cancelled';
      last.endTime = step.endedAt ?? last.endTime;
      last.assignee = step.completedBy ?? step.assignee ?? last.assignee;
      continue;
    }
    rows.push({
      key: step.stepId,
      taskKey: step.taskKey,
      name: step.name,
      kind: KIND_BY_STEP[step.kind],
      count: 1,
      open,
      canceled: step.status === 'cancelled',
      assignee: step.completedBy ?? step.assignee,
      startTime: step.createdAt,
      endTime: step.endedAt,
      decision: step.outcome,
    });
  }
  return rows;
}

function stepTime(iso: string): string {
  return formatDateTime(iso, {
    month: 'short',
    day: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  });
}

export default function ProcessTimeline({ processInstanceId, refreshKey }: ProcessTimelineProps) {
  const { t } = useTranslation('components');
  const navigate = useNavigate();
  const { username } = useAuth();
  const [state, setState] = useState<LoadedState | null>(null);
  const [failure, setFailure] = useState<Failure | null>(null);
  const [payFailure, setPayFailure] = useState<Failure | null>(null);

  // The pay link carries a capability token only the backend can mint, and
  // only for the user who started the case (docs/security.md rule 3).
  async function openPayment() {
    setPayFailure(null);
    try {
      navigate(await getPaymentLink(processInstanceId));
    } catch (e) {
      setPayFailure({ action: 'loadPayment', cause: e });
    }
  }

  const newest = useNewest();
  const shownFor = useRef<string | null>(null);

  const load = useCallback(async () => {
    const isNewest = newest();
    // Reading the same case again is silent: what is shown stays, also on a failure.
    const again = shownFor.current === processInstanceId;
    if (!again) {
      shownFor.current = null;
      setState(null);
      setFailure(null);
    }
    try {
      const history = await getCaseHistory(processInstanceId);
      const rows = buildRows(history.steps);
      const running = history.status === 'running';

      const open = history.openStep;
      const anchor = open?.taskKey ?? [...rows].reverse().find((r) => !r.canceled)?.taskKey ?? null;
      let upcoming: FlowNode[] = [];
      if (running && anchor) {
        const model = await getServiceModel(history.serviceKey);
        upcoming = nextSteps(flowGraph(model), anchor, 4);
      }

      if (!isNewest()) return;
      shownFor.current = processInstanceId;
      setFailure(null);
      setState({
        rows,
        upcoming,
        paymentDue:
          open?.kind === 'wait' &&
          open.taskKey === PAYMENT_ACTIVITY_ID &&
          history.startedBy === username,
      });
    } catch (e) {
      if (!again && isNewest()) setFailure({ action: 'loadHistory', cause: e });
    }
  }, [processInstanceId, username, newest]);

  useEffect(() => {
    void load();
  }, [load, refreshKey]);

  const error = failureText(t, failure);
  const payError = failureText(t, payFailure);

  if (error) {
    return (
      <div className="card timeline-card">
        <h2 className="card-title">{t('timeline.title')}</h2>
        <p className="form-error">{error}</p>
      </div>
    );
  }

  return (
    <div className="card timeline-card">
      <div className="card-head">
        <h2 className="card-title">{t('timeline.title')}</h2>
      </div>

      {!state && <p className="muted">{t('timeline.loading')}</p>}

      {state && state.paymentDue && (
        <div className="pay-alert">
          <span className="pay-alert-icon" aria-hidden="true">
            <CreditCard size={20} />
          </span>
          <span className="pay-alert-body">
            <strong>{t('timeline.paymentRequiredTitle')}</strong>{' '}
            {t('timeline.paymentRequiredBody')}
          </span>
          <button type="button" className="btn btn-primary pay-alert-btn" onClick={openPayment}>
            {t('timeline.openPaymentPage')}
            <ArrowRight aria-hidden="true" />
          </button>
        </div>
      )}
      {payError && <p className="form-error">{payError}</p>}

      {state && <Stepper state={state} />}
    </div>
  );
}

/** BPMN localNames of the upcoming steps worth showing (the model also holds the machinery). */
const MILESTONE_MODEL_TYPES = new Set([
  'userTask',
  'receiveTask',
  'businessRuleTask',
  'subProcess',
  'endEvent',
]);

/**
 * Compact horizontal milestone bar — dots joined by a progress line, one
 * label per step, completed in green, the current wait pulsing, the expected
 * remainder grayed out.
 */
function Stepper({ state }: { state: LoadedState }) {
  const { t } = useTranslation('components');
  const past = state.rows;
  const future = state.upcoming.filter(
    (s) => MILESTONE_MODEL_TYPES.has(s.type) && !past.some((p) => p.taskKey === s.id),
  );
  const listRef = useRef<HTMLOListElement>(null);

  const activeKey = past.find((row) => row.open)?.key;

  // A long case overflows the horizontal stepper, and the step the case is
  // parked on is usually past the visible edge. Scroll the list itself (not
  // the page) so that step sits in the middle.
  useEffect(() => {
    const list = listRef.current;
    const active = list?.querySelector<HTMLElement>('.step.active');
    if (!list || !active || list.scrollWidth <= list.clientWidth) return;
    const centred = active.offsetLeft + active.offsetWidth / 2 - list.clientWidth / 2;
    // RTL scroll offsets run from 0 at the start edge down to negative values.
    const rtl = getComputedStyle(list).direction === 'rtl';
    list.scrollLeft = rtl ? centred - (list.scrollWidth - list.clientWidth) : centred;
  }, [activeKey]);

  return (
    <ol className="stepper" ref={listRef}>
      {past.map((row) => {
        const when = stepTime(row.endTime ?? row.startTime);
        const meta = row.open
          ? t('timeline.since', { time: stepTime(row.startTime) })
          : row.canceled
            ? t('timeline.skipped')
            : row.kind === 'human' && row.assignee && !isUnlinkedOwner(row.assignee)
              ? `${row.assignee} · ${when}`
              : when;
        return (
          <li
            key={row.key}
            className={`step ${row.open ? 'active' : row.canceled ? 'canceled' : 'done'}`}
          >
            <span className="step-dot" aria-hidden="true">
              <KindIcon kind={row.kind} size={16} />
            </span>
            <span className="step-label">
              <KindLabel kind={row.kind} />
              {translateBackendName(t, row.name)}
              {row.count > 1 && (
                <span className="tl-count"> {t('timeline.repeat', { count: row.count })}</span>
              )}
            </span>
            {row.decision === 'approve' && (
              <span className="tl-chip approved">{t('common:status.approved')}</span>
            )}
            {row.decision === 'sendback' && (
              <span className="tl-chip sentback">{t('common:status.sentBack')}</span>
            )}
            {row.open && <span className="tl-chip waiting">{t('common:status.inProgress')}</span>}
            <span className="step-meta">{meta}</span>
          </li>
        );
      })}
      {future.map((step, i) => {
        const kind = KIND_BY_MODEL_TYPE[step.type] ?? null;
        return (
          <li key={`up-${step.id}`} className="step upcoming">
            <span className="step-dot" aria-hidden="true">
              {kind ? (
                <KindIcon kind={kind} size={16} />
              ) : (
                <span className="step-num">{past.length + i + 1}</span>
              )}
            </span>
            <span className="step-label">
              <KindLabel kind={kind} />
              {translateBackendName(t, step.name)}
            </span>
            <span className="step-meta">{t('timeline.upcoming')}</span>
          </li>
        );
      })}
    </ol>
  );
}

function KindIcon({ kind, size }: { kind: StepKind; size: number }) {
  const Icon = KIND_ICONS[kind];
  return <Icon size={size} strokeWidth={2.25} aria-hidden="true" />;
}

/** The icon is decorative, so screen readers get the kind as text instead. */
function KindLabel({ kind }: { kind: StepKind | null }) {
  const { t } = useTranslation('components');
  if (!kind) return null;
  return <span className="sr-only">{t(`timeline.kind.${kind}`)}: </span>;
}
