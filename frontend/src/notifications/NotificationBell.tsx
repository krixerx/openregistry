import { useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { NavLink } from 'react-router';
import { Bell } from 'lucide-react';
import { useNotifications } from './NotificationsProvider';

/** The header's link to the notifications, with the unread count; a rise is announced politely. */
export default function NotificationBell() {
  const { t } = useTranslation('notifications');
  const { active, unread } = useNotifications();
  const previous = useRef<number | null>(null);
  const [risen, setRisen] = useState<number | null>(null);

  useEffect(() => {
    const before = previous.current;
    previous.current = unread;
    if (before === null || unread === null || unread < before) setRisen(null);
    else if (unread > before) setRisen(unread);
  }, [unread]);

  if (!active) return null;
  const label = unread ? t('bell.unread', { count: unread }) : t('bell.label');
  return (
    <>
      <NavLink to="/notifications" className="icon-btn bell" aria-label={label} title={label}>
        <Bell aria-hidden="true" />
        {!!unread && (
          <span className="bell-count" aria-hidden="true">
            {unread > 99 ? '99+' : unread}
          </span>
        )}
      </NavLink>
      <span className="sr-only" role="status">
        {risen === null ? '' : t('bell.unread', { count: risen })}
      </span>
    </>
  );
}
