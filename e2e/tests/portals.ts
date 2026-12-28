/**
 * The back office has its own address, E2E_BACKOFFICE_URL; for a local portal it is port 3002 of
 * the same host.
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
