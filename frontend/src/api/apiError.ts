/**
 * The error every API client throws. `key` names the core text (`errors`
 * namespace) a page shows for it, so an unknown failure still reads in the
 * UI language: the backend's `code`, else the engine's error `type`, else the
 * HTTP status class, else `network`. The server's own message stays on the
 * error and in the console; it is not for the page.
 */
export interface ApiErrorInit {
  /** 0 when the request got no answer. */
  httpStatus: number;
  /** The backend's `{code, message}` envelope code. */
  backendCode?: string | null;
  /** The engine's error `type` (`VariablePolicyViolation`, ...). */
  engineType?: string | null;
  /** The server's message, or the status text when it sent none. */
  serverMessage: string;
  /** Overrides `Error.message`. */
  message?: string;
}

export class ApiError extends Error {
  readonly httpStatus: number;
  readonly backendCode: string | null;
  readonly engineType: string | null;
  readonly serverMessage: string;

  constructor(init: ApiErrorInit) {
    super(init.message ?? init.serverMessage);
    this.httpStatus = init.httpStatus;
    this.backendCode = init.backendCode ?? null;
    this.engineType = init.engineType ?? null;
    this.serverMessage = init.serverMessage;
    console.warn('API error', {
      status: this.httpStatus,
      code: this.backendCode,
      type: this.engineType,
      message: this.serverMessage,
    });
  }

  /** The backend's code, else `http_<status>` or `network`. */
  get code(): string {
    return this.backendCode ?? (this.httpStatus ? `http_${this.httpStatus}` : 'network');
  }
}

const NAMED_STATUSES = [400, 401, 403, 404, 409];

/**
 * The `errors:` keys to try for an error, most specific first (design D7), ending with one
 * that always exists. A code or engine type with no text of its own (an old
 * frontend against a newer server) therefore still reads as its HTTP status.
 */
export function errorKeys(e: {
  httpStatus: number;
  backendCode: string | null;
  engineType: string | null;
}): string[] {
  const keys: string[] = [];
  if (e.backendCode) keys.push(`errors:${e.backendCode}`);
  if (e.engineType) keys.push(`errors:engine.${e.engineType}`);
  if (e.httpStatus === 0) keys.push('errors:network');
  else if (NAMED_STATUSES.includes(e.httpStatus)) keys.push(`errors:http.${e.httpStatus}`);
  else keys.push(e.httpStatus >= 500 ? 'errors:http.5xx' : 'errors:http.4xx');
  return keys;
}

/** The keys of any caught value: an `ApiError`'s own, else `errors:network`. */
export function keysOf(e: unknown): string[] {
  return e instanceof ApiError ? errorKeys(e) : ['errors:network'];
}

export type ApiErrorClass<E extends ApiError> = new (init: ApiErrorInit) => E;

/** Reads an error response's body, which is the backend envelope, the engine's, or neither. */
export async function readErrorInit(res: Response): Promise<ApiErrorInit> {
  let text = '';
  try {
    text = await res.text();
  } catch {
    // An unreadable body leaves only the status.
  }
  let backendCode: string | null = null;
  let engineType: string | null = null;
  let serverMessage = text || res.statusText || 'Request failed';
  try {
    const body = JSON.parse(text) as { code?: unknown; type?: unknown; message?: unknown };
    if (typeof body.code === 'string' && body.code) backendCode = body.code;
    if (typeof body.type === 'string' && body.type) engineType = body.type;
    if (typeof body.message === 'string' && body.message) serverMessage = body.message;
  } catch {
    // Not JSON (e.g. a 403 from the security chain); the status decides.
  }
  return { httpStatus: res.status, backendCode, engineType, serverMessage };
}

/**
 * `fetch` that throws `Cls` for a refusal and for a request that got no
 * answer. `message` overrides the thrown error's `message` per status.
 */
export async function call<E extends ApiError>(
  Cls: ApiErrorClass<E>,
  input: string,
  init?: RequestInit,
  message?: (init: ApiErrorInit) => string,
): Promise<Response> {
  let res: Response;
  try {
    res = await fetch(input, init);
  } catch (cause) {
    const serverMessage = cause instanceof Error ? cause.message : String(cause);
    throw new Cls({ httpStatus: 0, serverMessage });
  }
  if (!res.ok) {
    const failure = await readErrorInit(res);
    throw new Cls(message ? { ...failure, message: message(failure) } : failure);
  }
  return res;
}
