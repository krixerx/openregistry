import express, { type NextFunction, type Request, type Response } from 'express';

/** A 10 MB document as base64, with room for the call around it. */
const MAX_BODY = '15mb';

const parse = express.json({ limit: MAX_BODY });

/** Reads the JSON body; mount it after the token check, so only signed-in callers send large ones. */
export function readBody(req: Request, res: Response, next: NextFunction): void {
  parse(req, res, (err?: unknown) => {
    if (!err) {
      next();
      return;
    }
    const tooLarge = (err as { status?: number }).status === 413;
    res.status(tooLarge ? 413 : 400).json({
      error: tooLarge ? 'payload_too_large' : 'invalid_request',
      message: tooLarge
        ? 'The request is too large. A document may be at most 10 MB.'
        : 'The request body is not valid JSON.',
    });
  });
}
