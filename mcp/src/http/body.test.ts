import type { AddressInfo } from 'node:net';
import type { Server } from 'node:http';
import express from 'express';
import { afterAll, beforeAll, describe, expect, it } from 'vitest';
import { readBody } from './body.js';

describe('readBody', () => {
  let server: Server;
  let url: string;

  beforeAll(async () => {
    const app = express();
    app.post('/', readBody, (req, res) => {
      res.json({ received: (req.body as { base64: string }).base64.length });
    });
    await new Promise<void>((resolve) => {
      server = app.listen(0, '127.0.0.1', resolve);
    });
    url = `http://127.0.0.1:${(server.address() as AddressInfo).port}/`;
  });

  afterAll(() => {
    server.close();
  });

  const send = (body: string) =>
    fetch(url, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body });

  it('takes a 10 MB document as base64', async () => {
    const base64 = Buffer.alloc(10 * 1024 * 1024).toString('base64');
    const res = await send(JSON.stringify({ base64 }));
    expect(res.status).toBe(200);
    expect(await res.json()).toEqual({ received: base64.length });
  });

  it('refuses a larger body with a typed error', async () => {
    const res = await send(JSON.stringify({ base64: 'a'.repeat(16 * 1024 * 1024) }));
    expect(res.status).toBe(413);
    expect(await res.json()).toMatchObject({ error: 'payload_too_large' });
  });

  it('refuses a body that is not JSON', async () => {
    const res = await send('{');
    expect(res.status).toBe(400);
    expect(await res.json()).toMatchObject({ error: 'invalid_request' });
  });
});
