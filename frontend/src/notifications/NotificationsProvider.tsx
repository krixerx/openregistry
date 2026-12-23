import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useRef,
  useState,
  type ReactNode,
} from 'react';
import { useLocation } from 'react-router';
import { useAuth } from '../auth/AuthProvider';
import { secondsLeft } from '../auth/SessionExpiryWarning';
import { listNotifications, markNotificationsRead } from '../api/notificationsApi';
import { BACKOFFICE } from '../portal';
import { openChangeStream } from './stream';
import { useNewest } from './useNewest';

/** How long `changed` events are collected before anything is read. */
export const COLLECT_MS = 500;

/** The cases that changed; null when any case may have. */
export type CaseChangeListener = (ids: ReadonlySet<string> | null) => void;

interface Notifications {
  /** True only for a signed-in applicant in the citizen portal. */
  active: boolean;
  unread: number | null;
  markRead: (ids: string[]) => Promise<void>;
  subscribe: (listener: CaseChangeListener) => () => void;
}

const NotificationsContext = createContext<Notifications>({
  active: false,
  unread: null,
  markRead: () => Promise.resolve(),
  subscribe: () => () => {},
});

export function useNotifications(): Notifications {
  return useContext(NotificationsContext);
}

export function useCaseChanges(listener: CaseChangeListener): void {
  const { subscribe } = useNotifications();
  const latest = useRef(listener);
  useEffect(() => {
    latest.current = listener;
  });
  useEffect(() => subscribe((ids) => latest.current(ids)), [subscribe]);
}

/** Holds the change stream and the unread count of a signed-in applicant. */
export function NotificationsProvider({ children }: { children: ReactNode }) {
  const { authenticated, isApplicant } = useAuth();
  const { pathname } = useLocation();
  const active = !BACKOFFICE && authenticated && isApplicant;
  const [unread, setUnread] = useState<number | null>(null);
  const listeners = useRef(new Set<CaseChangeListener>());
  const newest = useNewest();

  // A failed count keeps the last one and shows nothing: the next page change reads it again.
  const refresh = useCallback(() => {
    const isNewest = newest();
    listNotifications({ size: 1 })
      .then((page) => {
        if (isNewest()) setUnread(page.unread);
      })
      .catch(() => {});
  }, [newest]);

  useEffect(() => {
    if (active) refresh();
    else setUnread(null);
  }, [active, pathname, refresh]);

  useEffect(() => {
    if (!active) return;
    let timer: number | undefined;
    let ids = new Set<string>();
    let any = false;
    const flush = () => {
      timer = undefined;
      const changed = any ? null : ids;
      ids = new Set();
      any = false;
      // Reading with an ended session clears its tokens, and with them the "session has ended" bar.
      if ((secondsLeft() ?? 1) <= 0) return;
      refresh();
      listeners.current.forEach((listener) => listener(changed));
    };
    const collect = () => {
      timer ??= window.setTimeout(flush, COLLECT_MS);
    };
    const stop = openChangeStream({
      onOpen: () => {
        any = true;
        collect();
      },
      onChanged: (id) => {
        ids.add(id);
        collect();
      },
    });
    return () => {
      window.clearTimeout(timer);
      stop();
    };
  }, [active, refresh]);

  const markRead = useCallback(
    async (ids: string[]) => {
      if (ids.length === 0) return;
      const count = await markNotificationsRead(ids);
      // The answer to the marking is newer than any count still on its way.
      newest()();
      setUnread(count);
    },
    [newest],
  );

  const subscribe = useCallback((listener: CaseChangeListener) => {
    listeners.current.add(listener);
    return () => {
      listeners.current.delete(listener);
    };
  }, []);

  const value = useMemo(
    () => ({ active, unread, markRead, subscribe }),
    [active, unread, markRead, subscribe],
  );
  return <NotificationsContext.Provider value={value}>{children}</NotificationsContext.Provider>;
}
