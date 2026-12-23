/** Test double for the event stream's response: the test writes chunks and ends it. */
export function fakeStream(signal?: AbortSignal | null) {
  type Result = { done: boolean; value?: Uint8Array };
  const queue: Result[] = [];
  let waiting: { resolve: (r: Result) => void; reject: (e: unknown) => void } | null = null;
  const give = (result: Result) => {
    if (waiting) waiting.resolve(result);
    else queue.push(result);
    waiting = null;
  };
  signal?.addEventListener('abort', () => waiting?.reject(new Error('aborted')));
  const reader = {
    read: () =>
      new Promise<Result>((resolve, reject) => {
        const next = queue.shift();
        if (next) resolve(next);
        else waiting = { resolve, reject };
      }),
  };
  return {
    response: { ok: true, status: 200, body: { getReader: () => reader } } as unknown as Response,
    send: (text: string) => give({ done: false, value: new TextEncoder().encode(text) }),
    end: () => give({ done: true }),
  };
}
