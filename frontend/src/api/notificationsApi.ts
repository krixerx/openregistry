import { ensureFreshToken } from '../auth/keycloak';
import { ApiError, call } from './apiError';

/** A refusal from the notification endpoints, or no answer from them. */
export class NotificationsError extends ApiError {}

export interface Notification {
  id: string;
  /** `certificate_issued`, `sent_back`, `payment_due`, `certificate_withdrawn` or a newer one. */
  kind: string;
  processInstanceId: string;
  caseNumber: string | null;
  serviceKey: string | null;
  createdAt: string;
  read: boolean;
}

export interface NotificationPage {
  items: Notification[];
  /** What the filters match. */
  total: number;
  /** All the caller's unread ones, whatever the filters. */
  unread: number;
  page: number;
  size: number;
}

/** The most ids one mark request takes, and the largest page. */
export const MAX_BATCH = 200;

async function request<T>(path: string, init: RequestInit = {}): Promise<T> {
  const token = await ensureFreshToken();
  const res = await call(NotificationsError, path, {
    cache: 'no-store',
    ...init,
    headers: { ...init.headers, Authorization: `Bearer ${token}` },
  });
  return (await res.json()) as T;
}

export function listNotifications(
  query: { page?: number; size?: number; processInstanceId?: string; unread?: boolean } = {},
): Promise<NotificationPage> {
  const params = new URLSearchParams({
    page: String(query.page ?? 0),
    size: String(query.size ?? 20),
  });
  if (query.processInstanceId) params.set('processInstanceId', query.processInstanceId);
  if (query.unread) params.set('unread', 'true');
  return request(`/api/notifications?${params}`);
}

/** Marks them read and returns how many are still unread. */
export async function markNotificationsRead(ids: string[]): Promise<number> {
  let unread = 0;
  for (let at = 0; at < ids.length; at += MAX_BATCH) {
    const body = await request<{ unread: number }>('/api/notifications/read', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ ids: ids.slice(at, at + MAX_BATCH) }),
    });
    unread = body.unread;
  }
  return unread;
}
