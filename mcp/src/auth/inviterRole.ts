// Who may use send_account_invitation, and how often. It runs with a service account, so nothing
// behind it checks the caller (docs/mcp.md, "Who may invite").

import type { JWTPayload } from 'jose';

import { FixedWindowCounter } from '../http/fixedWindow.js';
import { REQUIRED_AUDIENCE } from './audience.js';

export const INVITER_ROLES = ['applicant', 'civil-servant', 'openregistry-admin'];

export const INVITER_AUDIENCE = REQUIRED_AUDIENCE;

/** `aud` may be a string, a list or missing. */
export function audiencesOf(claims: JWTPayload | undefined): string[] {
  const aud = claims?.aud;
  return Array.isArray(aud) ? aud : aud ? [aud] : [];
}

export function realmRolesOf(claims: JWTPayload | undefined): string[] {
  const realmAccess = claims?.realm_access as { roles?: string[] } | undefined;
  return realmAccess?.roles ?? [];
}

export function hasInviterAccess(claims: JWTPayload | undefined): boolean {
  return (
    audiencesOf(claims).includes(INVITER_AUDIENCE) &&
    realmRolesOf(claims).some((r) => INVITER_ROLES.includes(r))
  );
}

const HOUR_MS = 60 * 60 * 1000;

function positiveInt(raw: string | undefined, fallback: number): number {
  const n = Number(raw);
  return Number.isInteger(n) && n > 0 ? n : fallback;
}

/**
 * Per hour, for one user and for all together, so many new accounts cannot send mass mail either.
 */
export function createInvitationQuota(
  perUser: number,
  global: number,
  now: () => number = Date.now,
): (claims: JWTPayload | undefined) => { ok: true } | { ok: false; retryAfterSeconds: number } {
  const users = new FixedWindowCounter(perUser, HOUR_MS, now);
  const everyone = new FixedWindowCounter(global, HOUR_MS, now);
  return (claims) => {
    const own = users.tryConsume(String(claims?.sub ?? ''));
    if (!own.ok) return own;
    return everyone.tryConsume('*');
  };
}

/** Set by MCP_INVITES_PER_USER_PER_HOUR and MCP_INVITES_PER_HOUR. */
export const invitationQuota = createInvitationQuota(
  positiveInt(process.env.MCP_INVITES_PER_USER_PER_HOUR, 5),
  positiveInt(process.env.MCP_INVITES_PER_HOUR, 50),
);
