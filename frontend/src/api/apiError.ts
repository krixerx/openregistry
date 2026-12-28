/**
 * The error every API client throws. {@link errorKeys} names its text in the UI language; the
 * server's own message is only for the console.
 */
export interface ApiErrorInit {
  /** 0 when no answer came. */
  httpStatus: number;
  backendCode?: string | null;
  /** The engine's error `type` (`VariablePolicyViolation`, ...). */
  engineType?: string | null;
  /** The status text when the server sent none. */
  serverMessage: string;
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
 * The `errors:` keys to try, most specific first. The last always exists, so an unknown code still
 * reads as its HTTP status.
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

/** An `ApiError`'s own keys, else `errors:network`. */
export function keysOf(e: unknown): string[] {
  return e instanceof ApiError ? errorKeys(e) : ['errors:network'];
}

export type ApiErrorClass<E extends ApiError> = new (init: ApiErrorInit) => E;

/** The body may be the envelope of the backend, an error of the engine, or neither. */
export async function readErrorInit(res: Response): Promise<ApiErrorInit> {
  let text = '';
  try {
    text = await res.text();
  } catch {
    // The status is enough without a body.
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
    // Not JSON, for example a 403 of the security filter.
  }
  return { httpStatus: res.status, backendCode, engineType, serverMessage };
}

/**
 * `fetch` that throws `Cls` for a refusal and when no answer came. `message` sets the text of the
 * error per status.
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
