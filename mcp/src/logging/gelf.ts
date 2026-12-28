// Logs to the console and to Graylog as GELF over UDP (docs/logging.md). Written by hand, because
// every package here can see user tokens.

import { createSocket } from 'node:dgram';
import { hostname } from 'node:os';

const GRAYLOG_HOST = process.env.GRAYLOG_HOST ?? '';
const GRAYLOG_PORT = Number(process.env.GRAYLOG_GELF_UDP_PORT ?? 12201);
const SERVICE_NAME = process.env.LOG_SERVICE_NAME ?? 'mcp';

// GELF chunking is not implemented, so a message must fit one datagram of about 8 KB.
const MAX_DATAGRAM_BYTES = 7000;

export type LogLevel = 'debug' | 'info' | 'warn' | 'error';

/** Syslog severities. */
const SYSLOG_LEVEL: Record<LogLevel, number> = {
  debug: 7,
  info: 6,
  warn: 4,
  error: 3,
};

export interface GelfMessage {
  version: '1.1';
  host: string;
  short_message: string;
  timestamp: number;
  level: number;
  _service: string;
  _level_name: string;
  [additionalField: string]: string | number | boolean | null | undefined;
}

/** Set by server.ts, so the logger need not import it. */
let resolveUserId: () => string | undefined = () => undefined;

export function setUserIdResolver(resolver: () => string | undefined): void {
  resolveUserId = resolver;
}

export function buildGelfMessage(
  level: LogLevel,
  message: string,
  extra: Record<string, string | number | boolean | null | undefined> = {},
  userId?: string,
): GelfMessage {
  const payload: GelfMessage = {
    version: '1.1',
    host: hostname(),
    short_message: truncate(message, 1000),
    // In seconds, with milliseconds as the fraction.
    timestamp: Date.now() / 1000,
    level: SYSLOG_LEVEL[level],
    _service: SERVICE_NAME,
    _level_name: level.toUpperCase(),
  };
  if (userId) {
    payload._user_id = userId;
  }
  for (const [key, value] of Object.entries(extra)) {
    if (value === undefined) continue;
    // Graylog ignores fields without the underscore.
    payload[`_${key}`] = value;
  }
  return payload;
}

function truncate(value: string, maxLength: number): string {
  return value.length <= maxLength ? value : `${value.slice(0, maxLength - 1)}…`;
}

// Not connected, because a connected socket raises an error while Graylog restarts.
const socket = GRAYLOG_HOST ? createSocket('udp4') : undefined;
// Lets the process exit with the socket open.
socket?.unref();
socket?.on('error', (err) => {
  console.error('[gelf] socket error, log shipping degraded:', err.message);
});

function send(payload: GelfMessage): void {
  if (!socket) return;
  let buffer = Buffer.from(JSON.stringify(payload), 'utf8');
  if (buffer.byteLength > MAX_DATAGRAM_BYTES) {
    // Without the extra fields first, then a shorter message.
    const trimmed: GelfMessage = {
      ...payload,
      short_message: truncate(payload.short_message, 500),
      _truncated: true,
    };
    buffer = Buffer.from(JSON.stringify(trimmed), 'utf8');
  }
  socket.send(buffer, GRAYLOG_PORT, GRAYLOG_HOST, (err) => {
    if (err) console.error('[gelf] send failed:', err.message);
  });
}

function emit(
  level: LogLevel,
  message: string,
  extra?: Record<string, string | number | boolean | null | undefined>,
): void {
  const userId = resolveUserId();
  const consoleLine = `[${level.toUpperCase()}] ${message}${
    userId ? ` user_id=${userId}` : ''
  }${extra ? ` ${JSON.stringify(extra)}` : ''}`;
  if (level === 'error') console.error(consoleLine);
  else if (level === 'warn') console.warn(consoleLine);
  else console.log(consoleLine);

  send(buildGelfMessage(level, message, extra ?? {}, userId));
}

export const log = {
  debug: (message: string, extra?: Record<string, string | number | boolean | null | undefined>) =>
    emit('debug', message, extra),
  info: (message: string, extra?: Record<string, string | number | boolean | null | undefined>) =>
    emit('info', message, extra),
  warn: (message: string, extra?: Record<string, string | number | boolean | null | undefined>) =>
    emit('warn', message, extra),
  error: (message: string, extra?: Record<string, string | number | boolean | null | undefined>) =>
    emit('error', message, extra),
  get shipping(): boolean {
    return socket !== undefined;
  },
  get target(): string {
    return socket ? `${GRAYLOG_HOST}:${GRAYLOG_PORT}` : '(console only)';
  },
};
