// Checks the signature, expiry, issuer and audience of a token. The engine and the backend check it
// again, but clients need the 401 here, and nothing else checks the caller of
// send_account_invitation.

import { createRemoteJWKSet, jwtVerify, type JWTPayload } from 'jose';

import { REQUIRED_AUDIENCE } from './audience.js';

const KEYCLOAK_INTERNAL_URL = process.env.KEYCLOAK_INTERNAL_URL ?? 'http://keycloak:8080';
const KEYCLOAK_REALM = process.env.KEYCLOAK_REALM ?? 'openregistry';
const KEYCLOAK_ISSUER_URL =
  process.env.KEYCLOAK_ISSUER_URL ?? 'http://localhost:8180/realms/openregistry';

// Read over the internal network. `jose` keeps the keys and reads them again when Keycloak changes
// them.
const jwks = createRemoteJWKSet(
  new URL(`${KEYCLOAK_INTERNAL_URL}/realms/${KEYCLOAK_REALM}/protocol/openid-connect/certs`),
);

export async function verifyBearer(authHeader: string | undefined): Promise<{
  ok: boolean;
  /** Only when `ok`; for tools that decide themselves who may use them. */
  payload?: JWTPayload;
  reason?:
    | 'missing'
    | 'malformed'
    | 'invalid_signature'
    | 'expired'
    | 'wrong_issuer'
    | 'wrong_audience'
    | 'other';
}> {
  if (!authHeader) return { ok: false, reason: 'missing' };
  const match = authHeader.match(/^Bearer\s+(\S+)$/i);
  if (!match) return { ok: false, reason: 'malformed' };
  const token = match[1];
  try {
    const { payload } = await jwtVerify(token, jwks, {
      issuer: KEYCLOAK_ISSUER_URL,
      audience: REQUIRED_AUDIENCE,
    });
    return { ok: true, payload };
  } catch (err) {
    const { code, claim } = (err ?? {}) as { code?: string; claim?: string };
    if (code === 'ERR_JWT_EXPIRED') return { ok: false, reason: 'expired' };
    if (code === 'ERR_JWT_CLAIM_VALIDATION_FAILED') {
      return { ok: false, reason: claim === 'aud' ? 'wrong_audience' : 'wrong_issuer' };
    }
    if (code === 'ERR_JWS_SIGNATURE_VERIFICATION_FAILED')
      return { ok: false, reason: 'invalid_signature' };
    return { ok: false, reason: 'other' };
  }
}
