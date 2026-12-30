/** Client for the public invoice link. The token in it is the credential (docs/security.md rule 3). */

import { ApiError, call } from './apiError';

const BASE = '/api/public/invoices';

export interface InvoiceInfo {
  processDefinitionKey: string;
  /** In English, for example "Vehicle registration state fee". */
  serviceName: string;
  filename: string;
  createdAt: string;
}

export class InvoiceError extends ApiError {}

export async function getInvoice(token: string): Promise<InvoiceInfo> {
  const res = await call(InvoiceError, `${BASE}/${encodeURIComponent(token)}`, {
    cache: 'no-store',
  });
  return (await res.json()) as InvoiceInfo;
}

/** An address of the file that works for a minute. */
export async function getInvoiceDownload(token: string): Promise<string> {
  const res = await call(InvoiceError, `${BASE}/${encodeURIComponent(token)}/download`, {
    method: 'POST',
  });
  return ((await res.json()) as { url: string }).url;
}
