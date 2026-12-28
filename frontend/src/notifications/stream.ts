import { ensureFreshToken, keycloak, tokenIssuedAt, validToken } from '../auth/keycloak';
import { secondsLeft } from '../auth/SessionExpiryWarning';

export const STREAM_PATH = '/api/notifications/stream';

/** More than the 30 at which other calls renew, or they would keep an unused page signed in. */
const MIN_VALIDITY_SECONDS = 40;
/** Another call may have renewed the token meanwhile. */
const RECHECK_MS = 5000;
const FIRST_PAUSE_MS = 1000;
const MAX_PAUSE_MS = 60_000;
/** After this long the connection counts as good, and the pauses start over. */
const STABLE_MS = 30_000;
/** The backend sends a line every 25 seconds, so this silence means a dead connection. */
export const SILENCE_MS = 60_000;
/** Token times are whole seconds, so a click just before a renewal can look later than it. */
const CLOCK_GRACE_MS = 2000;

export interface StreamHandlers {
  /** Anything may have changed while it was closed. */
  onOpen: () => void;
  onChanged: (processInstanceId: string) => void;
}

/**
 * Returns the function that ends the stream. Renews the session only when the person has used the
 * page since the last renewal (docs/frontend.md, "Notifications and live updates").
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

/** Ends with the stream. */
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
