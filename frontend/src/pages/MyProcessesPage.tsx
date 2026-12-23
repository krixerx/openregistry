import { useCallback, useEffect, useMemo, useState, type MouseEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { Link, useNavigate } from 'react-router';
import {
  ArrowRight,
  ChevronRight,
  CreditCard,
  FolderOpen,
  PenLine,
  RotateCcw,
  RotateCw,
  Trash2,
} from 'lucide-react';
import {
  listProcessDefinitions,
  listTasks,
  serviceNameFor,
  type CamundaTask,
  type ProcessDefinition,
} from '../api/tasksApi';
import { listMyCases, type CaseSummary } from '../api/caseHistoryApi';
import { isApproved } from '../api/caseOutcome';
import Rosette from '../components/Rosette';
import { useAuth } from '../auth/AuthProvider';
import { deleteDraftCase, listDraftCaseIds } from '../api/draftCaseApi';
import { getPaymentLink } from '../api/paymentLinkApi';
import { translateBackendName } from '../i18n/backendNames';
import { formatDate } from '../i18n/format';
import { failureText, type Failure } from '../i18n/errorText';
import { useCaseChanges } from '../notifications/NotificationsProvider';
import { useNewest } from '../notifications/useNewest';
import { caseTarget, PAYMENT_ACTIVITY_ID, type CaseTarget } from './caseTarget';
import { categoryOf, type CategoryId } from '../services/categories';

/**
 * PartA — the applicant's "My cases" page. Action-first inbox: a
 * "Needs your attention" zone of category-tinted cards puts cases waiting on
 * the user up top; quieter rows show work parked with the back office;
 * completed work collapses into a disclosure.
 */

type RowStatus =
  | 'awaiting-submission'
  | 'sent-back'
  | 'payment-needed'
  | 'waiting-signatures'
  | 'under-review'
  | 'processing'
  | 'approved'
  | 'ended';

type Bucket = 'attention' | 'progress' | 'done';

const BUCKET_OF: Record<RowStatus, Bucket> = {
  'awaiting-submission': 'attention',
  'sent-back': 'attention',
  'payment-needed': 'attention',
  'waiting-signatures': 'progress',
  'under-review': 'progress',
  processing: 'progress',
  approved: 'done',
  ended: 'done',
};

interface ProcessRow {
  c: CaseSummary;
  serviceName: string;
  category: CategoryId;
  status: RowStatus;
  /** Reason text when the back office sent it back. */
  sendBackReason: string | null;
  /** Where the applicant acts on it. */
  target: CaseTarget;
  /** Name of the open wait state, e.g. "Wait for co-owner signature". */
  waitingOn: string | null;
  /** Started but never submitted; the applicant may still delete it. */
  isDraft: boolean;
}

/** i18n keys for the status pills; shared labels come from `common`. */
const STATUS_LABEL_KEYS: Record<RowStatus, string> = {
  'awaiting-submission': 'statuses.awaitingSubmission',
  'sent-back': 'statuses.sentBack',
  'payment-needed': 'common:status.paymentRequired',
  'waiting-signatures': 'statuses.waitingSignatures',
  'under-review': 'common:status.underReview',
  processing: 'statuses.processing',
  approved: 'common:status.approved',
  ended: 'statuses.ended',
};

const STATUS_PILL_CLASS: Record<RowStatus, string> = {
  'awaiting-submission': 'pill pill-primary',
  'sent-back': 'pill pill-warn',
  'payment-needed': 'pill pill-warn',
  'waiting-signatures': 'pill pill-primary',
  'under-review': 'pill pill-primary',
  processing: 'pill pill-primary',
  approved: 'pill pill-ok',
  ended: 'pill',
};

function buildRow(
  c: CaseSummary,
  serviceName: string,
  category: CategoryId,
  username: string,
  openTasks: CamundaTask[],
  isDraft: boolean,
): ProcessRow {
  const base = {
    c,
    serviceName,
    category,
    sendBackReason: null,
    target: caseTarget(c, username, openTasks),
    waitingOn: null,
    isDraft,
  };
  if (c.status !== 'running') {
    return { ...base, status: isApproved(c) ? 'approved' : 'ended' };
  }

  const step = c.openStep;
  // Applicant steps are assigned to the starter in both services, so "a step
  // assigned to me" generalises across services without hardcoding task ids;
  // any other open user step belongs to the back office.
  if (step?.kind === 'user' && step.assignee === username) {
    const reason = c.sendBackReason?.trim() ?? '';
    return {
      ...base,
      status: reason ? 'sent-back' : 'awaiting-submission',
      sendBackReason: reason || null,
    };
  }
  if (step?.kind === 'wait') {
    const status: RowStatus =
      step.taskKey === PAYMENT_ACTIVITY_ID ? 'payment-needed' : 'waiting-signatures';
    return { ...base, status, waitingOn: step.name };
  }
  if (step?.kind === 'user') return { ...base, status: 'under-review' };
  return { ...base, status: 'processing' };
}

export default function MyProcessesPage() {
  const { t } = useTranslation('my-processes');
  const { username } = useAuth();
  const [rows, setRows] = useState<ProcessRow[]>([]);
  const [loading, setLoading] = useState(true);
  const [failure, setFailure] = useState<Failure | null>(null);
  const error = failureText(t, failure);
  const newest = useNewest();

  const load = useCallback(
    async (background = false) => {
      const isNewest = newest();
      if (!background) {
        setLoading(true);
        setFailure(null);
      }
      try {
        const tasks = listTasks();
        const drafts = listDraftCaseIds();
        const [defs, cases, openTasks, draftIds] = await Promise.all([
          listProcessDefinitions(),
          listMyCases(),
          // Without the open tasks the cards still show, just without a direct link.
          // A background reload keeps what is shown instead.
          background ? tasks : tasks.catch(() => [] as CamundaTask[]),
          // Without the draft list the page still works, just without Delete.
          background ? drafts : drafts.catch(() => new Set<string>()),
        ]);
        const defById = new Map<string, ProcessDefinition>(defs.map((d) => [d.id, d]));
        const built = cases.map((c) => {
          const def = defById.get(c.processDefinitionId);
          return buildRow(
            c,
            serviceNameFor(defs, c.processDefinitionId, c.serviceKey),
            categoryOf(def?.key ?? c.serviceKey),
            username,
            openTasks,
            draftIds.has(c.processInstanceId),
          );
        });
        if (!isNewest()) return;
        setRows(built);
        setFailure(null);
      } catch (e) {
        if (!background && isNewest()) setFailure({ action: 'loadCases', cause: e });
      } finally {
        if (!background) setLoading(false);
      }
    },
    [username, newest],
  );

  useEffect(() => {
    void load();
  }, [load]);

  useCaseChanges(() => void load(true));

  const buckets = useMemo(() => {
    const grouped: Record<Bucket, ProcessRow[]> = { attention: [], progress: [], done: [] };
    for (const r of rows) grouped[BUCKET_OF[r.status]].push(r);
    const byNewest = (a: ProcessRow, b: ProcessRow) =>
      new Date(b.c.startedAt).getTime() - new Date(a.c.startedAt).getTime();
    grouped.attention.sort(byNewest);
    grouped.progress.sort(byNewest);
    grouped.done.sort((a, b) => {
      const ae = a.c.endedAt ? new Date(a.c.endedAt).getTime() : 0;
      const be = b.c.endedAt ? new Date(b.c.endedAt).getTime() : 0;
      return be - ae;
    });
    return grouped;
  }, [rows]);

  const showContent = !loading && !error;
  const isEmpty = showContent && rows.length === 0;

  return (
    <div className="mp">
      <div className="mp-head">
        <div>
          <h1 className="mp-title">{t('head.title')}</h1>
          {showContent && rows.length > 0 && (
            <p className="mp-kpi">
              <span className={`mp-kpi-strong${buckets.attention.length > 0 ? ' alert' : ''}`}>
                {t('head.kpi.waiting', { count: buckets.attention.length })}
              </span>
              {' · '}
              <span className="mp-kpi-strong">
                {t('head.kpi.inProgress', { count: buckets.progress.length })}
              </span>
              {' · '}
              <span className="mp-kpi-strong">
                {t('head.kpi.completed', { count: buckets.done.length })}
              </span>
            </p>
          )}
        </div>
        <button type="button" className="btn" onClick={() => void load()} disabled={loading}>
          <RotateCw aria-hidden="true" />
          {t('common:actions.refresh')}
        </button>
      </div>

      {loading && <p className="muted">{t('common:feedback.loading')}</p>}
      {error && <p className="form-error">{error}</p>}

      {isEmpty && (
        <div className="empty-state">
          <span className="empty-state-icon" aria-hidden="true">
            <FolderOpen size={26} />
          </span>
          <h2>{t('empty.title')}</h2>
          <p>{t('empty.body')}</p>
          <Link to="/" className="btn btn-primary">
            {t('empty.cta')}
            <ArrowRight aria-hidden="true" />
          </Link>
        </div>
      )}

      {showContent && buckets.attention.length > 0 && (
        <section className="mp-section">
          <h2 className="mp-section-title">{t('sections.attention')}</h2>
          <div className="mp-action-grid">
            {buckets.attention.map((r) => (
              <ActionCard
                key={r.c.processInstanceId}
                row={r}
                onDeleted={() =>
                  setRows((prev) =>
                    prev.filter((p) => p.c.processInstanceId !== r.c.processInstanceId),
                  )
                }
              />
            ))}
          </div>
        </section>
      )}

      {showContent && buckets.progress.length > 0 && (
        <section className="mp-section">
          <h2 className="mp-section-title">{t('sections.progress')}</h2>
          <div className="mp-row-list">
            {buckets.progress.map((r) => (
              <ProgressRow key={r.c.processInstanceId} row={r} />
            ))}
          </div>
        </section>
      )}

      {showContent && buckets.done.length > 0 && (
        <details
          className="mp-completed"
          open={buckets.attention.length === 0 && buckets.progress.length === 0}
        >
          <summary>
            {t('sections.completed')} <span className="muted">· {buckets.done.length}</span>
          </summary>
          <div className="mp-completed-body">
            {buckets.done.map((r) => (
              <ProgressRow key={r.c.processInstanceId} row={r} compact />
            ))}
          </div>
        </details>
      )}
    </div>
  );
}

function ActionCard({ row, onDeleted }: { row: ProcessRow; onDeleted: () => void }) {
  const { t } = useTranslation('my-processes');
  const [confirming, setConfirming] = useState(false);
  const [deleting, setDeleting] = useState(false);
  const [deleteFailure, setDeleteFailure] = useState<Failure | null>(null);
  const deleteError = failureText(t, deleteFailure);
  const isSentBack = row.status === 'sent-back';
  const isPayment = row.status === 'payment-needed';
  const navigate = useNavigate();
  // The backend mints the pay link for the case's starter; the case page is the fallback.
  const { to, pay } = row.target;
  async function openPayment(e: MouseEvent) {
    e.preventDefault();
    try {
      navigate(await getPaymentLink(row.c.processInstanceId));
    } catch {
      navigate(to);
    }
  }
  async function confirmDelete() {
    setDeleting(true);
    setDeleteFailure(null);
    try {
      await deleteDraftCase(row.c.processInstanceId);
      onDeleted();
    } catch (e) {
      setDeleteFailure({ action: 'deleteDraft', cause: e });
      setDeleting(false);
    }
  }
  const card = (
    <Link
      to={to}
      onClick={pay ? openPayment : undefined}
      className={`mp-action cat-${row.category}${isSentBack || isPayment ? ' sent-back' : ''}`}
    >
      <RowRosette row={row} detail="fine" />
      <span className="mp-action-body">
        <span className="mp-action-title">{translateBackendName(t, row.serviceName)}</span>
        <span className="mp-action-status">
          {isPayment ? (
            <CreditCard size={15} aria-hidden="true" />
          ) : isSentBack ? (
            <RotateCcw size={15} aria-hidden="true" />
          ) : (
            <PenLine size={15} aria-hidden="true" />
          )}
          {isPayment
            ? t('card.paymentNeeded')
            : isSentBack
              ? t('card.sentBack')
              : row.isDraft
                ? t('card.draft')
                : t('card.awaitingSubmission')}
        </span>
        {row.sendBackReason && (
          <span className="mp-action-reason">
            {t('card.reason', { reason: row.sendBackReason })}
          </span>
        )}
        <span className="mp-action-meta">
          {t('meta.started', { date: formatDate(row.c.startedAt) })}
          {row.c.caseNumber && ` · ${row.c.caseNumber}`}
        </span>
      </span>
      <span className="mp-action-cta">
        {isPayment ? t('card.ctaPay') : t('card.ctaOpen')}
        <ArrowRight size={16} aria-hidden="true" />
      </span>
    </Link>
  );
  if (!row.isDraft) return card;
  // The delete controls sit beside the card link, not inside it: a button
  // nested in an <a> is invalid and would also trigger the navigation.
  return (
    <div className="mp-action-wrap">
      {card}
      {confirming ? (
        <div className="mp-draft-confirm" role="group" aria-label={t('draft.confirm')}>
          <span>{t('draft.confirm')}</span>
          <button
            type="button"
            className="btn btn-small btn-danger"
            onClick={confirmDelete}
            disabled={deleting}
          >
            {t('draft.delete')}
          </button>
          <button
            type="button"
            className="btn btn-small"
            onClick={() => setConfirming(false)}
            disabled={deleting}
          >
            {t('draft.keep')}
          </button>
          {deleteError && <p className="form-error">{deleteError}</p>}
        </div>
      ) : (
        <button
          type="button"
          className="btn btn-small btn-ghost mp-draft-delete"
          onClick={() => setConfirming(true)}
        >
          <Trash2 size={15} aria-hidden="true" />
          {t('draft.delete')}
        </button>
      )}
    </div>
  );
}

function RowRosette({ row, detail }: { row: ProcessRow; detail: 'coarse' | 'fine' }) {
  return (
    <Rosette
      seed={row.c.caseNumber ?? row.c.processInstanceId}
      category={row.category}
      done={row.c.stepsDone}
      sealed={row.status === 'approved'}
      detail={detail}
    />
  );
}

function ProgressRow({ row, compact = false }: { row: ProcessRow; compact?: boolean }) {
  const { t } = useTranslation('my-processes');
  const isEnded = row.c.endedAt !== null;
  const to = `/processes/${row.c.processInstanceId}`;
  const action = isEnded ? t('row.view') : t('row.viewSubmission');
  return (
    <Link to={to} className={`mp-row cat-${row.category}${compact ? ' compact' : ''}`}>
      <RowRosette row={row} detail="coarse" />
      <span className="mp-row-body">
        <span className="mp-row-title">{translateBackendName(t, row.serviceName)}</span>
        <span className="mp-row-meta">
          {isEnded
            ? t('meta.ended', { date: formatDate(row.c.endedAt!) })
            : t('meta.started', { date: formatDate(row.c.startedAt) })}
          {row.c.caseNumber && ` · ${row.c.caseNumber}`}
          {!isEnded && row.waitingOn && ` · ${translateBackendName(t, row.waitingOn)}`}
        </span>
      </span>
      <span className="mp-row-right">
        <span className={STATUS_PILL_CLASS[row.status]}>{t(STATUS_LABEL_KEYS[row.status])}</span>
        <span className="mp-row-action">
          {action}
          <ChevronRight size={16} aria-hidden="true" />
        </span>
      </span>
    </Link>
  );
}
