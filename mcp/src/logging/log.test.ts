// The collector drops a wrong field without an error, so only a test shows it.

import { afterEach, describe, expect, it, vi } from 'vitest';
import { buildLogRequest } from './log.js';

function parts(...args: Parameters<typeof buildLogRequest>) {
  const resourceLogs = buildLogRequest(...args).resourceLogs[0]!;
  const record = resourceLogs.scopeLogs[0]!.logRecords[0]!;
  const attributes = Object.fromEntries(
    record.attributes.map((a) => [a.key, Object.values(a.value)[0]]),
  );
  return { resource: resourceLogs.resource, record, attributes };
}

describe('buildLogRequest', () => {
  it('sends the time in nanoseconds as a string', () => {
    const { record } = parts('info', 'started');

    expect(record.timeUnixNano).toMatch(/^\d{19}$/);
    expect(record.body).toEqual({ stringValue: 'started' });
  });

  it('maps levels to OpenTelemetry severities', () => {
    expect(parts('debug', 'x').record.severityNumber).toBe(5);
    expect(parts('info', 'x').record.severityNumber).toBe(9);
    expect(parts('warn', 'x').record.severityNumber).toBe(13);
    expect(parts('error', 'x').record.severityNumber).toBe(17);
    expect(parts('error', 'x').record.severityText).toBe('ERROR');
  });

  it('always carries the service name', () => {
    expect(parts('info', 'x').resource.attributes).toEqual([
      { key: 'service.name', value: { stringValue: 'mcp' } },
    ]);
  });

  it('carries user_id only when a user is known', () => {
    expect(parts('info', 'x', {}, 'bart').attributes.user_id).toBe('bart');
    expect('user_id' in parts('info', 'x').attributes).toBe(false);
  });

  it('keeps the type of caller fields and drops empty ones', () => {
    const { record } = parts('info', 'x', { tool: 'a', n: 2, ok: true, no: null, un: undefined });

    expect(record.attributes).toEqual([
      { key: 'tool', value: { stringValue: 'a' } },
      { key: 'n', value: { doubleValue: 2 } },
      { key: 'ok', value: { boolValue: true } },
    ]);
  });
});

describe('log', () => {
  afterEach(() => {
    vi.unstubAllEnvs();
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
    vi.resetModules();
  });

  it('posts to the collector, and a failure reaches only the console', async () => {
    vi.stubEnv('OTEL_EXPORTER_OTLP_ENDPOINT', 'http://collector:4318/');
    const fetchMock = vi.fn().mockRejectedValue(new Error('down'));
    vi.stubGlobal('fetch', fetchMock);
    vi.spyOn(console, 'log').mockImplementation(() => {});
    const error = vi.spyOn(console, 'error').mockImplementation(() => {});
    vi.resetModules();
    const { log } = await import('./log.js');

    log.info('x');

    await vi.waitFor(() => expect(error).toHaveBeenCalledWith('[log] send failed:', 'down'));
    expect(fetchMock.mock.calls[0]![0]).toBe('http://collector:4318/v1/logs');
  });

  it('sends nothing without an endpoint', async () => {
    vi.stubEnv('OTEL_EXPORTER_OTLP_ENDPOINT', '');
    const fetchMock = vi.fn();
    vi.stubGlobal('fetch', fetchMock);
    vi.spyOn(console, 'log').mockImplementation(() => {});
    vi.resetModules();
    const { log } = await import('./log.js');

    log.info('x');

    expect(fetchMock).not.toHaveBeenCalled();
    expect(log.target).toBe('(console only)');
  });
});
