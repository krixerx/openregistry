// @vitest-environment happy-dom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ensureFreshToken, keycloak } from '../auth/keycloak';
import { fakeStream } from './fakeStream';
import { openChangeStream, SILENCE_MS } from './stream';

const MINUTE = 60_000;

describe('openChangeStream', () => {
  let streams: ReturnType<typeof fakeStream>[];
  let requests: { url: string; init: RequestInit }[];
  let answer: (signal: AbortSignal) => Response;
  let stop: () => void = () => {};
  let visibility: DocumentVisibilityState;
  let silent: boolean;
  const onOpen = vi.fn();
  const onChanged = vi.fn();

  /** An access token issued now that lasts five minutes. */
  function issueToken(name = 'token-1') {
    const now = Math.floor(Date.now() / 1000);
    keycloak.token = name;
    keycloak.tokenParsed = { iat: now, exp: now + 300 };
  }

  /** As keycloak-js: renews only when less than `minValidity` seconds are left. */
  const updateToken = vi.fn(async (minValidity = 5) => {
    if (keycloak.tokenParsed!.exp! - Date.now() / 1000 > minValidity) return false;
    issueToken('token-2');
    return true;
  });
  const renewals = () => updateToken.mock.settledResults.filter((r) => r.value === true).length;

  beforeEach(() => {
    vi.useFakeTimers();
    vi.spyOn(Math, 'random').mockReturnValue(1);
    vi.spyOn(console, 'warn').mockImplementation(() => {});
    visibility = 'visible';
    vi.spyOn(document, 'visibilityState', 'get').mockImplementation(() => visibility);
    keycloak.authenticated = true;
    keycloak.timeSkew = 0;
    issueToken();
    vi.spyOn(keycloak, 'updateToken').mockImplementation(updateToken);
    silent = false;
    streams = [];
    requests = [];
    answer = (signal) => {
      const s = fakeStream(signal);
      streams.push(s);
      if (!silent) window.setInterval(() => s.send(':keep\n\n'), 25_000);
      return s.response;
    };
    vi.stubGlobal('fetch', async (url: string, init: RequestInit) => {
      requests.push({ url, init });
      return answer(init.signal!);
    });
    // The reads that follow an open renew a token with under 30 seconds left.
    onOpen.mockReset().mockImplementation(() => void ensureFreshToken());
    onChanged.mockReset();
    updateToken.mockClear();
  });

  afterEach(() => {
    stop();
    vi.useRealTimers();
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
    keycloak.authenticated = false;
    keycloak.token = undefined;
    keycloak.tokenParsed = undefined;
  });

  async function open() {
    stop = openChangeStream({ onOpen, onChanged });
    await vi.advanceTimersByTimeAsync(0);
  }

  const advance = (ms: number) => vi.advanceTimersByTimeAsync(ms);

  async function setVisibility(state: DocumentVisibilityState) {
    visibility = state;
    document.dispatchEvent(new Event('visibilitychange'));
    await advance(0);
  }

  it('sends the token in the header only', async () => {
    await open();
    expect(requests[0].url).toBe('/api/notifications/stream');
    expect(requests[0].init.headers).toMatchObject({ Authorization: 'Bearer token-1' });
    expect(onOpen).toHaveBeenCalledTimes(1);
  });

  it('reads changed events across chunk borders, with or without the space', async () => {
    await open();
    streams[0].send(':open\n\nevent:chan');
    streams[0].send('ged\ndata: case-1\r');
    streams[0].send('\n\r\n:keep\n\nevent: changed\ndata:case-2\n\nevent:other\ndata:x\n\n');
    await advance(0);
    expect(onChanged.mock.calls).toEqual([['case-1'], ['case-2']]);
  });

  it('pauses longer after each failure', async () => {
    answer = () => ({ ok: false, status: 503 }) as Response;
    await open();
    for (const pause of [1000, 2000, 4000, 8000]) {
      const before = requests.length;
      await advance(pause - 1);
      expect(requests).toHaveLength(before);
      await advance(1);
      expect(requests).toHaveLength(before + 1);
    }
  });

  it('waits a full minute after a refusal', async () => {
    answer = () => ({ ok: false, status: 401 }) as Response;
    await open();
    await advance(MINUTE - 1);
    expect(requests).toHaveLength(1);
  });

  it('renews no token for an untouched page, and reconnects once it is used', async () => {
    await open();
    await advance(30 * MINUTE);
    streams[0].end();
    await advance(30 * MINUTE);
    expect(requests).toHaveLength(1);
    expect(renewals()).toBe(0);

    document.dispatchEvent(new Event('pointerdown'));
    await advance(0);
    expect(renewals()).toBe(1);
    expect(requests[1].init.headers).toMatchObject({ Authorization: 'Bearer token-2' });
  });

  it('reconnects with a still valid token without renewing it', async () => {
    await open();
    streams[0].end();
    await advance(1000);
    expect(requests).toHaveLength(2);
    expect(renewals()).toBe(0);
  });

  it.each([
    [45, 2],
    [35, 1],
  ])('with %i seconds left on the token makes %i requests, renewing nothing', async (left, n) => {
    await open();
    await advance((300 - left - 1) * 1000);
    streams[0].end();
    await advance(1000);
    expect(requests).toHaveLength(n);
    expect(renewals()).toBe(0);
  });

  it('leaves an ended session alone when the page is used', async () => {
    keycloak.refreshTokenParsed = { exp: Math.floor(Date.now() / 1000) + 1800 };
    await open();
    await advance(31 * MINUTE);
    streams[0].end();
    await advance(MINUTE);
    document.dispatchEvent(new Event('pointerdown'));
    await advance(0);
    expect(updateToken).toHaveBeenCalledTimes(1);
    expect(requests).toHaveLength(1);
    keycloak.refreshTokenParsed = undefined;
  });

  it('reconnects when another call has renewed the token', async () => {
    await open();
    await advance(10 * MINUTE);
    streams[0].end();
    await advance(MINUTE);
    expect(requests).toHaveLength(1);
    issueToken('token-3');
    await advance(5000);
    expect(requests[1].init.headers).toMatchObject({ Authorization: 'Bearer token-3' });
    expect(renewals()).toBe(0);
  });

  it('does not count a click that led to the last renewal as later use', async () => {
    await open();
    await advance(999);
    document.dispatchEvent(new Event('pointerdown'));
    issueToken('token-3');
    await advance(10 * MINUTE);
    streams[0].end();
    await advance(MINUTE);
    expect(renewals()).toBe(0);
  });

  it('closes while the page is hidden and opens again on return', async () => {
    await open();
    await setVisibility('hidden');
    expect(requests[0].init.signal!.aborted).toBe(true);
    await advance(10 * MINUTE);
    expect(requests).toHaveLength(1);

    await setVisibility('visible');
    expect(requests).toHaveLength(2);
    expect(onOpen).toHaveBeenCalledTimes(2);
  });

  it('gives up a connection that has gone silent and opens another', async () => {
    silent = true;
    await open();
    await advance(SILENCE_MS - 1);
    expect(requests[0].init.signal!.aborted).toBe(false);
    await advance(1);
    expect(requests[0].init.signal!.aborted).toBe(true);
    await advance(1000);
    expect(requests).toHaveLength(2);
    expect(renewals()).toBe(0);
  });

  it('closes for good when stopped', async () => {
    await open();
    stop();
    expect(requests[0].init.signal!.aborted).toBe(true);
    await advance(10 * MINUTE);
    expect(requests).toHaveLength(1);
  });
});
