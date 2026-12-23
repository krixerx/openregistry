import { useCallback, useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Bell } from 'lucide-react';
import { listNotifications, MAX_BATCH, type Notification } from '../api/notificationsApi';
import { failureText, type Failure } from '../i18n/errorText';
import { formatDateTime } from '../i18n/format';
import { kindKey } from './kinds';
import { useCaseChanges, useNotifications } from './NotificationsProvider';

/**
 * The case's unread notifications as highlighted lines. Showing them marks them read; they stay
 * until the page is left. Mount it with the case as `key`.
 */
export default function CaseNews({ processInstanceId }: { processInstanceId: string }) {
  const { t } = useTranslation('notifications');
  const { active, markRead } = useNotifications();
  const [items, setItems] = useState<Notification[]>([]);
  const [failure, setFailure] = useState<Failure | null>(null);
  const error = failureText(t, failure);
  const mounted = useRef(true);

  // A re-read is silent: what is shown stays, and the next change tries again.
  const read = useCallback(
    async (again = false) => {
      let found: Notification[];
      try {
        found = (await listNotifications({ processInstanceId, unread: true, size: MAX_BATCH }))
          .items;
      } catch (e) {
        if (mounted.current && !again) setFailure({ action: 'loadNotifications', cause: e });
        return;
      }
      if (!mounted.current) return;
      setFailure(null);
      if (found.length === 0) return;
      setItems((shown) => [...found.filter((n) => !shown.some((s) => s.id === n.id)), ...shown]);
      try {
        await markRead(found.map((n) => n.id));
      } catch (e) {
        if (mounted.current) setFailure({ action: 'markNotifications', cause: e });
      }
    },
    [processInstanceId, markRead],
  );

  useEffect(() => {
    mounted.current = true;
    if (active) void read();
    return () => {
      mounted.current = false;
    };
  }, [active, read]);

  useCaseChanges((ids) => {
    if (active && (!ids || ids.has(processInstanceId))) void read(true);
  });

  return (
    <>
      {error && <p className="form-error">{error}</p>}
      {items.length > 0 && (
        <ul className="case-news" aria-label={t('caseNews')}>
          {items.map((n) => (
            <li key={n.id}>
              <Bell size={18} aria-hidden="true" />
              <strong>{t(kindKey(n.kind))}</strong>
              <span className="case-news-time">{formatDateTime(n.createdAt)}</span>
            </li>
          ))}
        </ul>
      )}
    </>
  );
}
