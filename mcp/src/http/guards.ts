// Guards in front of /mcp: the Host and Origin check against DNS rebinding, and the rate limits.

import type { NextFunction, Request, RequestHandler, Response } from 'express';
import { hostHeaderValidation } from '@modelcontextprotocol/sdk/server/middleware/hostHeaderValidation.js';
import { rateLimit, ipKeyGenerator } from 'express-rate-limit';
import type { JWTPayload } from 'jose';

/**
 * MCP_ALLOWED_HOSTS, names without ports, replaces the default: the host of MCP_RESOURCE_URL and
 * the loopback names.
 */
export function allowedHostsFromEnv(env: NodeJS.ProcessEnv = process.env): string[] {
  const explicit = (env.MCP_ALLOWED_HOSTS ?? '')
    .split(',')
    .map((h) => h.trim().toLowerCase())
    .filter(Boolean);
  if (explicit.length > 0) return explicit;
  const hosts = new Set(['localhost', '127.0.0.1', '[::1]']);
  try {
    hosts.add(new URL(env.MCP_RESOURCE_URL ?? 'http://localhost:3000/mcp').hostname.toLowerCase());
  } catch {
    // Only the loopback names then.
  }
  return [...hosts];
}

function forbidden(res: Response, message: string): void {
  res.status(403).json({ jsonrpc: '2.0', error: { code: -32000, message }, id: null });
}

/**
 * Only browsers send an Origin, and a page that rebinds its domain sends its own. Compares names
 * without ports, since the port differs per ingress.
 */
export function hostAndOriginGuard(allowed: string[]): RequestHandler {
  const hostCheck = hostHeaderValidation(allowed);
  return (req: Request, res: Response, next: NextFunction) => {
    hostCheck(req, res, () => {
      const origin = req.header('origin');
      if (origin === undefined) return next();
      let hostname: string;
      try {
        hostname = new URL(origin).hostname.toLowerCase();
      } catch {
        return forbidden(res, 'Invalid Origin header');
      }
      if (!allowed.includes(hostname)) return forbidden(res, `Invalid Origin: ${hostname}`);
      next();
    });
  };
}

function tooMany(_req: Request, res: Response): void {
  res.status(429).json({
    jsonrpc: '2.0',
    error: { code: -32000, message: 'Too many requests. Wait a minute and try again.' },
    id: null,
  });
}

/**
 * Goes before the token check, so junk tokens cannot keep it busy. Needs `trust proxy` to see the
 * address of the client.
 */
export function perIpLimiter(limitPerMinute: number): RequestHandler {
  return rateLimit({
    windowMs: 60_000,
    limit: limitPerMinute,
    standardHeaders: 'draft-7',
    legacyHeaders: false,
    keyGenerator: (req) => ipKeyGenerator(req.ip ?? ''),
    handler: tooMany,
  });
}

/** Goes after the token check. Behind a proxy many users can share one address. */
export function perUserLimiter(limitPerMinute: number): RequestHandler {
  return rateLimit({
    windowMs: 60_000,
    limit: limitPerMinute,
    standardHeaders: 'draft-7',
    legacyHeaders: false,
    keyGenerator: (req, res) => {
      const sub = (res.locals.claims as JWTPayload | undefined)?.sub;
      return sub ? `sub:${sub}` : `ip:${ipKeyGenerator(req.ip ?? '')}`;
    },
    handler: tooMany,
  });
}
