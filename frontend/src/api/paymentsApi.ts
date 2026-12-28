/**
 * Client for the public payment endpoints. They only show the bill and start a checkout; only the
 * provider's signed callback makes a fee paid (docs/security.md rule 4).
 */

import { ApiError, call } from './apiError';

const BASE = '/api/public/payments';

export interface PaymentStatus {
  processDefinitionKey: string;
  /** In English, for example "Vehicle registration state fee". */
  serviceName: string;
  /** The authority that gets the fee. */
  recipient: string;
  amount: number;
  currency: string;
  /** The same for every payment of the case. */
  reference: string;
  /** "pending" | "paid" */
  status: string;
}

export interface CheckoutResponse {
  sessionId: string;
  /** The provider's page, in the demo `/mock-bank/:sessionId`. */
  redirectUrl: string;
}

export class PaymentError extends ApiError {}

async function request<T>(url: string, init?: RequestInit): Promise<T> {
  const res = await call(PaymentError, url, {
    ...init,
    headers: {
      'Content-Type': 'application/json',
      ...(init?.headers ?? {}),
    },
  });
  return (await res.json()) as T;
}

export function getStatus(token: string): Promise<PaymentStatus> {
  return request(`${BASE}/${encodeURIComponent(token)}`);
}

export function checkout(token: string): Promise<CheckoutResponse> {
  return request(`${BASE}/${encodeURIComponent(token)}/checkout`, { method: 'POST' });
}
