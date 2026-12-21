/**
 * The two portals' addresses. The back office is internal, so it has its own URL: E2E_BACKOFFICE_URL,
 * or for a local citizen portal the same host on port 3002, where docker compose publishes it.
 */
const citizen = process.env.E2E_BASE_URL ?? 'https://companylab.ai';

export function isLocalUrl(url: string): boolean {
  try {
    return ['localhost', '127.0.0.1'].includes(new URL(url).hostname);
  } catch {
    return false;
  }
}

export function backofficeURL(): string {
  if (process.env.E2E_BACKOFFICE_URL) return process.env.E2E_BACKOFFICE_URL;
  if (!isLocalUrl(citizen)) return '';
  const url = new URL(citizen);
  url.port = '3002';
  return url.origin;
}
