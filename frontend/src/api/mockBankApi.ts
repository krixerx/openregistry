/** Client for the demo payment provider. With a real provider this file goes away. */

import { call } from './apiError';
import { PaymentError } from './paymentsApi';

const BASE = '/api/public/mock-provider/sessions';

export interface BankSession {
  sessionId: string;
  merchantName: string;
  reference: string;
  amount: number;
  currency: string;
  /** "OPEN" | "PAID" | "CANCELLED" */
  status: string;
  /** The page to return to, `/pay/<token>`. */
  returnPath: string;
}

async function request(path: string, init?: RequestInit): Promise<BankSession> {
  const res = await call(PaymentError, BASE + path, init);
  return (await res.json()) as BankSession;
}

export function getSession(sessionId: string): Promise<BankSession> {
  return request(`/${encodeURIComponent(sessionId)}`);
}

export function pay(sessionId: string): Promise<BankSession> {
  return request(`/${encodeURIComponent(sessionId)}/pay`, { method: 'POST' });
}

export function cancel(sessionId: string): Promise<BankSession> {
  return request(`/${encodeURIComponent(sessionId)}/cancel`, { method: 'POST' });
}

/** Null for anything but a pay page of this portal, so the demo bank is no open redirect. */
export function safeReturnPath(path: string | undefined): string | null {
  return path && /^\/pay\/[A-Za-z0-9_.-]+$/.test(path) ? path : null;
}
