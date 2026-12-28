/**
 * Client for co-signing, `/api/public/consent/<purpose>/<token>`, the same for every purpose. No
 * sign-in: the token in the URL is the credential (docs/security.md rule 3).
 */

import { ApiError, call } from './apiError';

/** What another party may see: no email or token. */
export interface ConsentParty {
  /** "applicant", "p1", ...; the same within a round. */
  partyId: string;
  name: string;
  isApplicant: boolean;
  /** "pending" | "approved" | "rejected" */
  status: string;
  signedAt: string | null;
  reason: string | null;
}

/** A list holds people by name. */
export type ConsentDetail = string | number | { name: string }[] | null;

export interface ConsentStatus {
  processInstanceId: string;
  applicantName: string;
  /** The party whose token opened the page. */
  current: ConsentParty | null;
  parties: ConsentParty[];
  /** "pending" | "confirmed_waiting" | "ready_to_send" | "sent" | "rejected" */
  state: string;
  rejectedBy: string | null;
  rejectionReason: string | null;
  /** In the order of the purpose's file. */
  details: Record<string, ConsentDetail>;
  /** File name, or null when there is none. */
  documents: Record<string, string | null>;
}

export class ConsentError extends ApiError {}

function base(purpose: string, token: string): string {
  return `/api/public/consent/${encodeURIComponent(purpose)}/${encodeURIComponent(token)}`;
}

async function request<T>(url: string, init?: RequestInit): Promise<T> {
  const res = await call(ConsentError, url, {
    ...init,
    headers: { 'Content-Type': 'application/json', ...(init?.headers ?? {}) },
  });
  return (await res.json()) as T;
}

export function getStatus(purpose: string, token: string): Promise<ConsentStatus> {
  return request<ConsentStatus>(`${base(purpose, token)}/status`);
}

export function approve(purpose: string, token: string): Promise<ConsentStatus> {
  return request<ConsentStatus>(base(purpose, token), {
    method: 'POST',
    body: JSON.stringify({ decision: 'approve' }),
  });
}

export function reject(purpose: string, token: string, reason: string): Promise<ConsentStatus> {
  return request<ConsentStatus>(base(purpose, token), {
    method: 'POST',
    body: JSON.stringify({ decision: 'reject', reason }),
  });
}

/** Forwards the case once every party has signed; any party may do it. */
export function send(purpose: string, token: string): Promise<ConsentStatus> {
  return request<ConsentStatus>(`${base(purpose, token)}/send`, { method: 'POST' });
}

export function getDocumentDownloadUrl(
  purpose: string,
  token: string,
  name: string,
): Promise<{ url: string }> {
  return request<{ url: string }>(
    `${base(purpose, token)}/documents/${encodeURIComponent(name)}/download-url`,
  );
}
