// Calls the engine and the backend with the caller's own token, and turns every answer into one
// shape. Never renews a token: that is up to the client.

const ENGINE_URL = process.env.ENGINE_URL ?? 'http://cib7:8080';

const BUSINESS_URL = process.env.BUSINESS_URL ?? 'http://backend:8085';

export interface EngineEnvelope<T = unknown> {
  ok: boolean;
  status: number;
  code?: string;
  message?: string;
  retryable?: boolean;
  data?: T;
}

export interface EngineRequestOptions {
  /** With the "Bearer " prefix. */
  bearer: string;
  method?: 'GET' | 'POST' | 'PUT' | 'DELETE';
  query?: Record<string, string | undefined>;
  /** Sent as JSON. */
  body?: unknown;
  /** Sent as Accept-Language; its form is already checked. */
  acceptLanguage?: string;
}

/** As engineRequest, for the `/api` of the backend. */
export async function businessRequest<T = unknown>(
  path: string,
  opts: EngineRequestOptions,
): Promise<EngineEnvelope<T>> {
  return requestAgainst(BUSINESS_URL, path, opts);
}

export async function engineRequest<T = unknown>(
  path: string,
  opts: EngineRequestOptions,
): Promise<EngineEnvelope<T>> {
  return requestAgainst(ENGINE_URL, path, opts);
}

async function requestAgainst<T = unknown>(
  baseUrl: string,
  path: string,
  opts: EngineRequestOptions,
): Promise<EngineEnvelope<T>> {
  if (!opts.bearer) {
    return {
      ok: false,
      status: 401,
      code: 'no_bearer',
      message:
        'MCP tool invoked without an Authorization header. Re-authenticate via Claude Desktop.',
      retryable: false,
    };
  }

  const url = new URL(path, baseUrl);
  if (opts.query) {
    for (const [k, v] of Object.entries(opts.query)) {
      if (v !== undefined) url.searchParams.set(k, v);
    }
  }

  const headers: Record<string, string> = {
    Authorization: opts.bearer,
    Accept: 'application/json',
  };
  if (opts.body !== undefined) {
    headers['Content-Type'] = 'application/json';
  }
  if (opts.acceptLanguage) {
    headers['Accept-Language'] = opts.acceptLanguage;
  }

  let res: Response;
  try {
    res = await fetch(url.toString(), {
      method: opts.method ?? 'GET',
      headers,
      body: opts.body !== undefined ? JSON.stringify(opts.body) : undefined,
    });
  } catch (e) {
    return {
      ok: false,
      status: 0,
      code: 'unreachable',
      message: `Service unreachable at ${baseUrl}: ${(e as Error).message}`,
      retryable: true,
    };
  }

  // Other 4xx answers keep their text, so the agent can explain them.
  if (res.status === 401) {
    return {
      ok: false,
      status: 401,
      code: 'engine_unauthorized',
      message:
        'Engine rejected the Bearer token. Claude Desktop should re-authenticate against Keycloak.',
      retryable: false,
    };
  }
  if (res.status === 403) {
    const refusal = await backendRefusal(res);
    return {
      ok: false,
      status: 403,
      code: refusal?.code ?? 'forbidden',
      message:
        refusal?.message ??
        'Engine denied access to this resource for the authenticated user. Check group memberships and BPMN candidateGroups.',
      retryable: false,
    };
  }
  if (res.status >= 500) {
    const refusal = await backendRefusal(res);
    return {
      ok: false,
      status: res.status,
      code: refusal?.code ?? 'engine_error',
      message: refusal?.message ?? `Engine returned ${res.status} ${res.statusText}`,
      retryable: true,
    };
  }
  if (!res.ok) {
    const body = await res.text().catch(() => '');
    return {
      ok: false,
      status: res.status,
      code: 'engine_4xx',
      message: body || `Engine returned ${res.status} ${res.statusText}`,
      retryable: false,
    };
  }

  const data = (await res.json().catch(() => null)) as T | null;
  return { ok: true, status: res.status, data: data ?? (undefined as unknown as T) };
}

/** Keeps the reason the backend gives in `{code, message}`. */
async function backendRefusal(res: Response): Promise<{ code: string; message: string } | null> {
  const body = (await res.json().catch(() => null)) as { code?: unknown; message?: unknown } | null;
  if (body && typeof body.code === 'string' && typeof body.message === 'string') {
    return { code: body.code, message: body.message };
  }
  return null;
}

export function engineBaseUrl(): string {
  return ENGINE_URL;
}
