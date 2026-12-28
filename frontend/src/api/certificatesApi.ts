/**
 * Client for certificates: the public check behind the QR code, and the back office's view and
 * withdrawal.
 */

import { keycloak, ensureFreshToken } from '../auth/keycloak';
import { ApiError, call } from './apiError';

export class CertificateError extends ApiError {}

export type CertificateStatus = 'valid' | 'withdrawn';

/** What anyone holding the link may see. */
export interface PublicCertificate {
  status: CertificateStatus;
  serviceKey: string;
  number: string;
  /** As printed on it. */
  subject: string;
  issuedOn: string;
  withdrawnOn: string | null;
  rosetteSeed: string;
}

/** As the back office sees it. */
export interface CaseCertificate {
  number: string;
  subject: string;
  issuedOn: string;
  status: CertificateStatus;
  withdrawnAt: string | null;
  withdrawnBy: string | null;
  withdrawnReason: string | null;
}

/** An answer without a known status must never read as either status. */
function known<T extends { status: string }>(body: T): T {
  if (body.status !== 'valid' && body.status !== 'withdrawn') {
    throw new CertificateError({ httpStatus: 502, serverMessage: 'unknown certificate status' });
  }
  return body;
}

export async function verifyCertificate(token: string): Promise<PublicCertificate> {
  const res = await call(
    CertificateError,
    `/api/public/certificates/${encodeURIComponent(token)}`,
    { cache: 'no-store' },
  );
  return known((await res.json()) as PublicCertificate);
}

async function authHeaders(): Promise<Record<string, string>> {
  const token = keycloak.authenticated ? await ensureFreshToken() : null;
  return token ? { Authorization: `Bearer ${token}` } : {};
}

function caseUrl(processInstanceId: string): string {
  return `/api/backoffice/cases/${encodeURIComponent(processInstanceId)}/certificate`;
}

/** Null when the case has issued none. */
export async function getCaseCertificate(
  processInstanceId: string,
): Promise<CaseCertificate | null> {
  try {
    const res = await call(CertificateError, caseUrl(processInstanceId), {
      cache: 'no-store',
      headers: await authHeaders(),
    });
    return known((await res.json()) as CaseCertificate);
  } catch (e) {
    if (e instanceof CertificateError && e.httpStatus === 404) return null;
    throw e;
  }
}

export async function withdrawCertificate(
  processInstanceId: string,
  reason: string,
): Promise<CaseCertificate> {
  const res = await call(CertificateError, `${caseUrl(processInstanceId)}/withdrawal`, {
    method: 'POST',
    headers: { ...(await authHeaders()), 'Content-Type': 'application/json' },
    body: JSON.stringify({ reason }),
  });
  return known((await res.json()) as CaseCertificate);
}
