// Calls the admin API of Keycloak as `openregistry-backend`, because an invitation creates the
// account of someone else.

const KEYCLOAK_INTERNAL_URL = process.env.KEYCLOAK_INTERNAL_URL ?? 'http://keycloak:8080';
const KEYCLOAK_REALM = process.env.KEYCLOAK_REALM ?? 'openregistry';
const CLIENT_ID = process.env.KEYCLOAK_ADMIN_CLIENT_ID ?? 'openregistry-backend';
// No default, or a missing setting would go unnoticed. Read on use, so the other tools work without
// it.
const CLIENT_SECRET = process.env.KEYCLOAK_ADMIN_CLIENT_SECRET;

function requireClientSecret(): string {
  if (!CLIENT_SECRET) {
    throw new Error(
      'KEYCLOAK_ADMIN_CLIENT_SECRET is not set — required for the Keycloak admin API (send_account_invitation).',
    );
  }
  return CLIENT_SECRET;
}

const TOKEN_URL = `${KEYCLOAK_INTERNAL_URL}/realms/${KEYCLOAK_REALM}/protocol/openid-connect/token`;
export const ADMIN_BASE = `${KEYCLOAK_INTERNAL_URL}/admin/realms/${KEYCLOAK_REALM}`;

interface CachedToken {
  token: string;
  expiresAtMs: number;
}
let cached: CachedToken | null = null;

async function fetchServiceToken(): Promise<CachedToken> {
  const body = new URLSearchParams({
    grant_type: 'client_credentials',
    client_id: CLIENT_ID,
    client_secret: requireClientSecret(),
  });
  const res = await fetch(TOKEN_URL, {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body,
  });
  if (!res.ok) {
    const text = await res.text();
    throw new Error(`Service-account token fetch failed: ${res.status} ${text.slice(0, 300)}`);
  }
  const data = (await res.json()) as { access_token: string; expires_in: number };
  return {
    token: data.access_token,
    expiresAtMs: Date.now() + data.expires_in * 1000,
  };
}

export async function getServiceToken(): Promise<string> {
  if (cached && cached.expiresAtMs > Date.now() + 5000) {
    return cached.token;
  }
  cached = await fetchServiceToken();
  return cached.token;
}

export interface AdminEnvelope<T> {
  ok: boolean;
  status: number;
  code?: string;
  message?: string;
  data?: T;
  /** From the `Location` header of a new user. */
  locationId?: string;
}

export async function adminRequest<T = unknown>(
  path: string,
  init: {
    method?: 'GET' | 'POST' | 'PUT' | 'DELETE';
    query?: Record<string, string>;
    body?: unknown;
  } = {},
): Promise<AdminEnvelope<T>> {
  const token = await getServiceToken();
  const qs = init.query ? '?' + new URLSearchParams(init.query).toString() : '';
  const res = await fetch(`${ADMIN_BASE}${path}${qs}`, {
    method: init.method ?? 'GET',
    headers: {
      'Content-Type': 'application/json',
      Authorization: `Bearer ${token}`,
    },
    body: init.body !== undefined ? JSON.stringify(init.body) : undefined,
  });

  const location = res.headers.get('Location') ?? '';
  const locationId = location.split('/').pop() || undefined;
  const text = await res.text();
  let data: unknown = undefined;
  if (text) {
    try {
      data = JSON.parse(text);
    } catch {
      data = text;
    }
  }

  if (!res.ok) {
    return {
      ok: false,
      status: res.status,
      code: res.status === 409 ? 'CONFLICT' : 'KEYCLOAK_ERROR',
      message: typeof data === 'string' ? data : JSON.stringify(data),
    };
  }

  return {
    ok: true,
    status: res.status,
    data: data as T,
    locationId,
  };
}
