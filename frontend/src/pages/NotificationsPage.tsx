import { useCallback, useEffect, useState, type MouseEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { Link, useNavigate } from 'react-router';
import { Bell, CheckCheck } from 'lucide-react';
import { getCaseHistory } from '../api/caseHistoryApi';
import { listNotifications, type Notification } from '../api/notificationsApi';
import { getPaymentLink } from '../api/paymentLinkApi';
import { listProcessDefinitions, listTasksByInstance } from '../api/tasksApi';
import { useAuth } from '../auth/AuthProvider';
import { translateBackendName } from '../i18n/backendNames';
import { failureText, type Failure } from '../i18n/errorText';
import { formatDateTime } from '../i18n/format';
import { kindKey } from '../notifications/kinds';
import { useCaseChanges, useNotifications } from '../notifications/NotificationsProvider';
import { useNewest } from '../notifications/useNewest';
import { caseTarget } from './caseTarget';

export const PAGE_SIZE = 20;

/** The kinds that ask the applicant to do something, so they lead to where it is done. */
const ACTIONABLE = ['sent_back', 'payment_due'];

interface Loaded {
  items: Notification[];
  total: number;
  /** BPMN service name by process definition key. */
  services: Map<string, string>;
}

/** All the applicant's notifications, newest first, a page at a time. */
export default function NotificationsPage() {
  const { t } = useTranslation('notifications');
  const navigate = useNavigate();
  const { username } = useAuth();
  const { markRead } = useNotifications();
  const [page, setPage] = useState(0);
  const [loaded, setLoaded] = useState<Loaded | null>(null);
  /** Kept when a page fails to load, so the pager stays usable. */
  const [total, setTotal] = useState(0);
  const [loading, setLoading] = useState(true);
  const [failure, setFailure] = useState<Failure | null>(null);
  const [marking, setMarking] = useState(false);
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
        const defs = listProcessDefinitions();
        const [result, services] = await Promise.all([
          listNotifications({ page, size: PAGE_SIZE }),
          // Service names are a label only; the list works without them.
          background ? defs : defs.catch(() => []),
        ]);
        if (!isNewest()) return;
        setTotal(result.total);
        setLoaded({
          items: result.items,
          total: result.total,
          services: new Map(services.map((d) => [d.key, d.name ?? d.key])),
        });
        setFailure(null);
      } catch (e) {
        if (background || !isNewest()) return;
        setLoaded(null);
        setFailure({ action: 'loadNotifications', cause: e });
      } finally {
        if (!background) setLoading(false);
      }
    },
    [page, newest],
  );

  useEffect(() => {
    void load();
  }, [load]);

  useCaseChanges(() => void load(true));

  const unreadShown = (loaded?.items ?? []).filter((n) => !n.read).map((n) => n.id);

  async function markAll() {
    setMarking(true);
    setFailure(null);
    try {
      await markRead(unreadShown);
      newest()();
      setLoaded(
        (l) =>
          l && {
            ...l,
            items: l.items.map((n) => (unreadShown.includes(n.id) ? { ...n, read: true } : n)),
          },
      );
    } catch (e) {
      setFailure({ action: 'markNotifications', cause: e });
    } finally {
      setMarking(false);
    }
  }

  /** Goes where the case's row on My cases goes; the case page when that cannot be told. */
  async function openCase(processInstanceId: string) {
    const fallback = `/processes/${processInstanceId}`;
    try {
      const [history, tasks] = await Promise.all([
        getCaseHistory(processInstanceId),
        listTasksByInstance(processInstanceId).catch(() => []),
      ]);
      const target = caseTarget(history, username, tasks);
      navigate(target.pay ? await getPaymentLink(processInstanceId) : target.to);
    } catch {
      navigate(fallback);
    }
  }

  function open(e: MouseEvent, n: Notification) {
    // A failure leaves it unread, and the list shows that the next time.
    if (!n.read) void markRead([n.id]).catch(() => {});
    const plain = e.button === 0 && !e.metaKey && !e.ctrlKey && !e.shiftKey && !e.altKey;
    if (!plain || !ACTIONABLE.includes(n.kind)) return;
    e.preventDefault();
    void openCase(n.processInstanceId);
  }

  const pages = Math.ceil(total / PAGE_SIZE);

  return (
    <div className="mp notifications">
      <div className="mp-head">
        <h1 className="mp-title">{t('page.title')}</h1>
        {!!loaded?.items.length && (
          <button
            type="button"
            className="btn"
            onClick={() => void markAll()}
            disabled={marking || unreadShown.length === 0}
          >
            <CheckCheck aria-hidden="true" />
            {t('page.markAll')}
          </button>
        )}
      </div>

      {loading && <p className="muted">{t('common:feedback.loading')}</p>}
      {error && <p className="form-error">{error}</p>}

      {!loading && loaded && loaded.total === 0 && (
        <div className="empty-state">
          <span className="empty-state-icon" aria-hidden="true">
            <Bell size={26} />
          </span>
          <p>{t('page.empty')}</p>
        </div>
      )}

      {!loading && loaded && loaded.items.length > 0 && (
        <ul className="notification-list">
          {loaded.items.map((n) => (
            <li key={n.id}>
              <Link
                to={`/processes/${n.processInstanceId}`}
                className={`notification${n.read ? '' : ' unread'}`}
                onClick={(e) => open(e, n)}
              >
                <span className="notification-title">
                  {t(kindKey(n.kind))}
                  {!n.read && <span className="pill pill-primary">{t('page.new')}</span>}
                </span>
                <span className="notification-meta">
                  {[
                    n.serviceKey &&
                      translateBackendName(t, loaded.services.get(n.serviceKey) ?? n.serviceKey),
                    n.caseNumber,
                    formatDateTime(n.createdAt),
                  ]
                    .filter(Boolean)
                    .join(' · ')}
                </span>
              </Link>
            </li>
          ))}
        </ul>
      )}

      {pages > 1 && (
        <nav className="notification-pages" aria-label={t('page.pagesLabel')}>
          <button
            type="button"
            className="btn"
            onClick={() => setPage(page - 1)}
            disabled={page === 0}
          >
            {t('page.previous')}
          </button>
          <span>{t('page.pageOf', { page: page + 1, pages })}</span>
          <button
            type="button"
            className="btn"
            onClick={() => setPage(page + 1)}
            disabled={page + 1 >= pages}
          >
            {t('page.next')}
          </button>
        </nav>
      )}
    </div>
  );
}
