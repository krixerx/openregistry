// Every request needs a token, the handshake too: a client opens the login only when the server
// refuses the connection itself (docs/mcp.md).

import type { NextFunction, Request, Response } from 'express';
import type { JWTPayload } from 'jose';

import type { verifyBearer } from './verify.js';

/**
 * Answers 401 with the address of the resource metadata. An expired token gets the same answer,
 * which makes the client renew it.
 */
export function requireBearer(
  verify: typeof verifyBearer,
  metadataUrl: string,
): (req: Request, res: Response, next: NextFunction) => Promise<void> {
  return async (req, res, next) => {
    const result = await verify(req.header('authorization'));
    if (!result.ok) {
      const reason = result.reason ?? 'other';
      res
        .status(401)
        .set(
          'WWW-Authenticate',
          `Bearer resource_metadata="${metadataUrl}", error="invalid_token", error_description="${reason}"` +
            (reason === 'missing' ? ', scope="openid"' : ''),
        )
        .json({ error: 'unauthorized', reason, resource_metadata: metadataUrl });
      return;
    }
    res.locals.claims = result.payload as JWTPayload;
    next();
  };
}
