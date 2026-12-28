import { keycloak, ensureFreshToken } from '../auth/keycloak';
import { ApiError, call } from './apiError';

export class PaymentLinkError extends ApiError {}

/**
 * The `/pay/<token>` path of a case. Only the user who started the case gets one (docs/security.md
 * rule 3).
 */
export async function getPaymentLink(processInstanceId: string): Promise<string> {
  const token = keycloak.authenticated ? await ensureFreshToken() : null;
  const res = await call(
    PaymentLinkError,
    `/api/cases/${encodeURIComponent(processInstanceId)}/payment-link`,
    { headers: token ? { Authorization: `Bearer ${token}` } : {} },
    (e) => `payment link unavailable (${e.httpStatus})`,
  );
  const body = (await res.json()) as { path: string };
  return body.path;
}
