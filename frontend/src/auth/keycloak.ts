import Keycloak from 'keycloak-js';
import { BACKOFFICE } from '../portal';

/**
 * A setting from `/env.js`, else from the build, else the local default. An empty string counts as
 * unset: the entrypoint and an unset Docker ARG both write one.
 */
function envOr(name: string, fallback: string): string {
  const runtimeKey = name.replace(/^VITE_/, '') as keyof NonNullable<Window['__ENV__']>;
  const runtime = window.__ENV__?.[runtimeKey];
  if (runtime && runtime.length > 0) return runtime;
  const v = import.meta.env[name] as string | undefined;
  return v && v.length > 0 ? v : fallback;
}

export const keycloak = new Keycloak({
  url: envOr('VITE_KEYCLOAK_URL', 'http://localhost:8180'),
  realm: envOr('VITE_KEYCLOAK_REALM', 'openregistry'),
  clientId: envOr(
    'VITE_KEYCLOAK_CLIENT_ID',
    BACKOFFICE ? 'openregistry-backoffice' : 'openregistry-frontend',
  ),
});

/** Renews the token when it has less than this left. Treat a failure as signed out. */
export async function ensureFreshToken(minValiditySeconds = 30): Promise<string> {
  await keycloak.updateToken(minValiditySeconds);
  if (!keycloak.token) {
    throw new Error('Keycloak token unavailable after refresh');
  }
  return keycloak.token;
}

/** Never renews: null when the token does not stay valid for `seconds` more. */
export function validToken(seconds: number): string | null {
  const exp = keycloak.tokenParsed?.exp;
  if (!exp || !keycloak.token) return null;
  return exp + (keycloak.timeSkew ?? 0) - Date.now() / 1000 > seconds ? keycloak.token : null;
}

/** In the clock of this browser, in ms; 0 without a token. */
export function tokenIssuedAt(): number {
  const iat = keycloak.tokenParsed?.iat;
  return iat ? (iat + (keycloak.timeSkew ?? 0)) * 1000 : 0;
}
