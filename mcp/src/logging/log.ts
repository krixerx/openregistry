// Logs to the console and to the OpenTelemetry Collector as OTLP/HTTP JSON (docs/logging.md).
// Written by hand, because every package here can see user tokens.

const ENDPOINT = process.env.OTEL_EXPORTER_OTLP_ENDPOINT?.replace(/\/+$/, '') ?? '';
const SERVICE_NAME = process.env.OTEL_SERVICE_NAME ?? 'mcp';
const TIMEOUT_MS = 5000;

export type LogLevel = 'debug' | 'info' | 'warn' | 'error';
export type LogFields = Record<string, string | number | boolean | null | undefined>;

/** OpenTelemetry's severity numbers. */
const SEVERITY: Record<LogLevel, number> = {
  debug: 5,
  info: 9,
  warn: 13,
  error: 17,
};

interface KeyValue {
  key: string;
  value: { stringValue: string } | { doubleValue: number } | { boolValue: boolean };
}

/** Set by server.ts, so the logger need not import it. */
let resolveUserId: () => string | undefined = () => undefined;

export function setUserIdResolver(resolver: () => string | undefined): void {
  resolveUserId = resolver;
}

function attribute(key: string, value: string | number | boolean): KeyValue {
  if (typeof value === 'number') return { key, value: { doubleValue: value } };
  if (typeof value === 'boolean') return { key, value: { boolValue: value } };
  return { key, value: { stringValue: value } };
}

export function buildLogRequest(
  level: LogLevel,
  message: string,
  extra: LogFields = {},
  userId?: string,
) {
  const attributes: KeyValue[] = [];
  for (const [key, value] of Object.entries(extra)) {
    if (value !== undefined && value !== null) attributes.push(attribute(key, value));
  }
  if (userId) attributes.push(attribute('user_id', userId));
  return {
    resourceLogs: [
      {
        resource: { attributes: [attribute('service.name', SERVICE_NAME)] },
        scopeLogs: [
          {
            scope: { name: 'mcp' },
            logRecords: [
              {
                timeUnixNano: `${Date.now()}000000`,
                severityNumber: SEVERITY[level],
                severityText: level.toUpperCase(),
                body: { stringValue: message },
                attributes,
              },
            ],
          },
        ],
      },
    ],
  };
}

/** Never awaited and never throws: a request does not wait for its log line. */
async function send(request: ReturnType<typeof buildLogRequest>): Promise<void> {
  try {
    const response = await fetch(`${ENDPOINT}/v1/logs`, {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify(request),
      signal: AbortSignal.timeout(TIMEOUT_MS),
    });
    await response.arrayBuffer();
    if (!response.ok) console.error(`[log] the collector answered ${response.status}`);
  } catch (err) {
    console.error('[log] send failed:', err instanceof Error ? err.message : String(err));
  }
}

function emit(level: LogLevel, message: string, extra?: LogFields): void {
  const userId = resolveUserId();
  const consoleLine = `[${level.toUpperCase()}] ${message}${
    userId ? ` user_id=${userId}` : ''
  }${extra ? ` ${JSON.stringify(extra)}` : ''}`;
  if (level === 'error') console.error(consoleLine);
  else if (level === 'warn') console.warn(consoleLine);
  else console.log(consoleLine);

  if (ENDPOINT) void send(buildLogRequest(level, message, extra, userId));
}

export const log = {
  debug: (message: string, extra?: LogFields) => emit('debug', message, extra),
  info: (message: string, extra?: LogFields) => emit('info', message, extra),
  warn: (message: string, extra?: LogFields) => emit('warn', message, extra),
  error: (message: string, extra?: LogFields) => emit('error', message, extra),
  get target(): string {
    return ENDPOINT || '(console only)';
  },
};
