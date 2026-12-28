// Logs to Graylog as mcp/src/logging/gelf.ts does (docs/logging.md). A copy, because the two have
// no common package. No user_id: no user stands behind a call.

const { createSocket } = require('node:dgram');
const { hostname } = require('node:os');

const GRAYLOG_HOST = process.env.GRAYLOG_HOST || '';
const GRAYLOG_PORT = Number(process.env.GRAYLOG_GELF_UDP_PORT || 12201);
const SERVICE_NAME = process.env.LOG_SERVICE_NAME || 'pdf-renderer';

// Syslog severities.
const SYSLOG_LEVEL = { debug: 7, info: 6, warn: 4, error: 3 };
// GELF chunking is not implemented, so a record must fit one datagram.
const MAX_DATAGRAM_BYTES = 7000;

// Not connected, because a connected socket raises an error while Graylog restarts.
const socket = GRAYLOG_HOST ? createSocket('udp4') : null;
if (socket) {
  socket.unref();
  socket.on('error', (err) => console.error('[gelf] socket error:', err.message));
}

function emit(level, message, extra) {
  const line = `[${level.toUpperCase()}] ${message}${extra ? ` ${JSON.stringify(extra)}` : ''}`;
  if (level === 'error') console.error(line);
  else if (level === 'warn') console.warn(line);
  else console.log(line);

  if (!socket) return;

  const payload = {
    version: '1.1',
    host: hostname(),
    short_message: String(message).slice(0, 1000),
    // In seconds, with milliseconds as the fraction.
    timestamp: Date.now() / 1000,
    level: SYSLOG_LEVEL[level],
    _service: SERVICE_NAME,
    _level_name: level.toUpperCase(),
  };
  for (const [key, value] of Object.entries(extra || {})) {
    if (value === undefined) continue;
    // Graylog ignores fields without the underscore.
    payload[`_${key}`] = value;
  }

  let buffer = Buffer.from(JSON.stringify(payload), 'utf8');
  if (buffer.byteLength > MAX_DATAGRAM_BYTES) {
    payload.short_message = payload.short_message.slice(0, 500);
    payload._truncated = true;
    buffer = Buffer.from(JSON.stringify(payload), 'utf8');
  }
  socket.send(buffer, GRAYLOG_PORT, GRAYLOG_HOST, (err) => {
    if (err) console.error('[gelf] send failed:', err.message);
  });
}

module.exports = {
  log: {
    info: (message, extra) => emit('info', message, extra),
    warn: (message, extra) => emit('warn', message, extra),
    error: (message, extra) => emit('error', message, extra),
    target: socket ? `${GRAYLOG_HOST}:${GRAYLOG_PORT}` : '(console only)',
  },
};
