import { ensureFreshToken, keycloak, tokenIssuedAt, validToken } from '../auth/keycloak';
import { secondsLeft } from '../auth/SessionExpiryWarning';

export const STREAM_PATH = '/api/notifications/stream';

/**
 * A token with less left than this is not used: the reads that follow an open renew one with
 * under 30 seconds left, which would extend the session of an untouched page.
 */
const MIN_VALIDITY_SECONDS = 40;
/** How often a waiting client looks whether another API call has renewed the token. */
const RECHECK_MS = 5000;
const FIRST_PAUSE_MS = 1000;
const MAX_PAUSE_MS = 60_000;
/** A stream that lived this long was a working one, so the pauses start over. */
const STABLE_MS = 30_000;
/** The backend sends a line every 25 seconds, so this long without one means a dead connection. */
export const SILENCE_MS = 60_000;
/** Token times are whole seconds, so a click just before a renewal can look later than it. */
const CLOCK_GRACE_MS = 2000;

export interface StreamHandlers {
  /** The stream has opened; anything may have changed while there was none. */
  onOpen: () => void;
  onChanged: (processInstanceId: string) => void;
}

/**
 * Keeps the event stream open while the page is in view and returns the function that ends it.
 * It never renews the Keycloak session unless the person has used the page since the last
 * renewal (design D5 of add-applicant-notifications).
 */
export function openChangeStream(handlers: StreamHandlers): () => void {
  let stopped = false;
  let current: AbortController | null = null;
  let timer: number | undefined;
  let failures = 0;
  let waiting = false;
  let lastUse = 0;

  function schedule(ms: number) {
    window.clearTimeout(timer);
    timer = window.setTimeout(() => void connect(), ms);
  }

  async function connect() {
    window.clearTimeout(timer);
    if (stopped || current || document.visibilityState === 'hidden') return;
    if (!keycloak.authenticated) return;
    waiting = false;
    let token = validToken(MIN_VALIDITY_SECONDS);
    // Renewing an ended session clears its tokens, and with them the "session has ended" bar.
    const ended = (secondsLeft() ?? 1) <= 0;
    if (!token && (ended || lastUse <= tokenIssuedAt() + CLOCK_GRACE_MS)) {
      waiting = true;
      schedule(RECHECK_MS);
      return;
    }
    const controller = new AbortController();
    current = controller;
    let openedAt: number | null = null;
    let refused = false;
    let silence: number | undefined;
    const heard = () => {
      window.clearTimeout(silence);
      silence = window.setTimeout(() => controller.abort(), SILENCE_MS);
    };
    heard();
    try {
      token ??= await ensureFreshToken(MIN_VALIDITY_SECONDS);
      if (current !== controller) return;
      const res = await fetch(STREAM_PATH, {
        cache: 'no-store',
        headers: { Accept: 'text/event-stream', Authorization: `Bearer ${token}` },
        signal: controller.signal,
      });
      refused = res.status === 401 || res.status === 403;
      if (res.ok && res.body && !controller.signal.aborted) {
        openedAt = Date.now();
        handlers.onOpen();
        await readEvents(res.body, controller.signal, handlers.onChanged, heard);
      }
    } catch (e) {
      if (current === controller) console.warn('Change stream interrupted', e);
    } finally {
      window.clearTimeout(silence);
    }
    if (current !== controller) return;
    current = null;
    if (openedAt !== null && Date.now() - openedAt >= STABLE_MS) failures = 0;
    const pause = refused ? MAX_PAUSE_MS : Math.min(FIRST_PAUSE_MS * 2 ** failures, MAX_PAUSE_MS);
    failures += 1;
    schedule(pause * (0.75 + Math.random() * 0.25));
  }

  function disconnect() {
    window.clearTimeout(timer);
    waiting = false;
    current?.abort();
    current = null;
  }

  function onUse() {
    lastUse = Date.now();
    if (waiting) void connect();
  }

  function onVisibility() {
    if (document.visibilityState === 'hidden') {
      disconnect();
      return;
    }
    lastUse = Date.now();
    failures = 0;
    void connect();
  }

  document.addEventListener('pointerdown', onUse, true);
  document.addEventListener('keydown', onUse, true);
  document.addEventListener('visibilitychange', onVisibility);
  void connect();

  return () => {
    stopped = true;
    disconnect();
    document.removeEventListener('pointerdown', onUse, true);
    document.removeEventListener('keydown', onUse, true);
    document.removeEventListener('visibilitychange', onVisibility);
  };
}

/** Reads a server-sent event stream until it ends, reporting each `changed` event. */
async function readEvents(
  body: ReadableStream<Uint8Array>,
  signal: AbortSignal,
  onChanged: (processInstanceId: string) => void,
  onBytes: () => void,
): Promise<void> {
  const reader = body.getReader();
  const decoder = new TextDecoder();
  let buffer = '';
  let event = '';
  let data = '';
  for (;;) {
    const { done, value } = await reader.read();
    if (done || signal.aborted) return;
    onBytes();
    buffer += decoder.decode(value, { stream: true });
    // A trailing \r waits for the next chunk, which may bring its \n.
    const lines = buffer.split(/\r\n|\r(?!$)|\n/);
    buffer = lines.pop() ?? '';
    for (const line of lines) {
      if (line === '') {
        if (event === 'changed' && data) onChanged(data);
        event = '';
        data = '';
        continue;
      }
      const colon = line.indexOf(':');
      if (colon === 0) continue;
      const field = colon < 0 ? line : line.slice(0, colon);
      const text = colon < 0 ? '' : line.slice(colon + 1).replace(/^ /, '');
      if (field === 'event') event = text;
      else if (field === 'data') data = text;
    }
  }
}
