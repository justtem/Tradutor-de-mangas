import type { NextFunction, Request, Response } from 'express';
import { ZodError } from 'zod';
import { redactSecrets } from '../security/urlSafety';

const ALLOWED_HOSTNAMES = new Set(['127.0.0.1', 'localhost', '[::1]', '::1']);

function extractHostname(hostHeader: string): string | null {
  const trimmed = hostHeader.trim().toLowerCase();
  if (!trimmed) return null;
  if (trimmed.startsWith('[')) {
    const closeIdx = trimmed.indexOf(']');
    if (closeIdx === -1) return null;
    return trimmed.slice(0, closeIdx + 1);
  }
  const colonIdx = trimmed.indexOf(':');
  return colonIdx === -1 ? trimmed : trimmed.slice(0, colonIdx);
}

export function localOriginAndHostGuard(
  req: Request,
  res: Response,
  next: NextFunction,
): void {
  const hostHeader = req.headers.host;
  if (hostHeader) {
    const hostname = extractHostname(hostHeader);
    if (!hostname || !ALLOWED_HOSTNAMES.has(hostname)) {
      res.status(403).json({ error: 'Host não autorizado.' });
      return;
    }
  }

  const originHeader = req.headers.origin;
  if (originHeader) {
    try {
      const parsed = new URL(originHeader);
      const isHttp = parsed.protocol === 'http:' || parsed.protocol === 'https:';
      if (!isHttp || !ALLOWED_HOSTNAMES.has(parsed.hostname.toLowerCase())) {
        res.status(403).json({ error: 'Origem não autorizada.' });
        return;
      }
    } catch {
      res.status(403).json({ error: 'Origem inválida.' });
      return;
    }
  }

  next();
}

export function apiErrorHandler(
  err: unknown,
  _req: Request,
  res: Response,
  _next: NextFunction,
): void {
  if (err instanceof ZodError) {
    res.status(400).json({
      error: 'Dados de entrada inválidos.',
      details: err.issues.map((i) => i.message),
    });
    return;
  }

  if (err instanceof SyntaxError && 'status' in err) {
    res.status(400).json({ error: 'JSON malformado.' });
    return;
  }

  const statusCode =
    typeof err === 'object' &&
    err !== null &&
    'statusCode' in err &&
    typeof (err as { statusCode?: unknown }).statusCode === 'number'
      ? (err as { statusCode: number }).statusCode
      : 500;

  const safeMsg =
    statusCode < 500 && err instanceof Error
      ? redactSecrets(err.message)
      : 'Erro interno ao processar a solicitação.';

  res.status(statusCode).json({ error: safeMsg });
}
