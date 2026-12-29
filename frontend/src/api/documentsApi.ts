import type { TFunction } from 'i18next';
/**
 * Client for `/api/documents`. The files themselves go to and from storage through presigned URLs,
 * the only calls that leave the portal's origin.
 */

import { keycloak, ensureFreshToken } from '../auth/keycloak';
import { ApiError, call } from './apiError';

const BASE = '/api/documents';

export interface UploadUrlInput {
  filename: string;
  contentType: string;
  size: number;
  scope: 'pending' | 'process';
  /** Required when `scope` is `process`. */
  scopeId?: string;
}

export interface UploadUrlResponse {
  key: string;
  url: string;
  headers: Record<string, string>;
  /** In seconds. */
  expiresIn: number;
}

export interface AttachmentRegisterInput {
  key: string;
  filename: string;
  contentType: string;
  category: DocumentCategory;
}

export interface AttachmentResponse {
  attachmentId: string;
}

/** One of the document service's `documents.json`; only the system makes a `generated-` one. */
export type DocumentCategory = string;

export interface DocumentEntry {
  id: string;
  category: DocumentCategory;
  filename: string;
  contentType: string;
  createdAt: string | null;
  uploaderUserId: string | null;
}

export interface CaseDocumentEntry {
  id: string;
  processInstanceId: string;
  category: DocumentCategory;
  filename: string;
  contentType: string;
  createdAt: string;
}

export interface DownloadUrlResponse {
  url: string;
  expiresIn: number;
}

export class DocumentsApiError extends ApiError {}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const token = keycloak.authenticated ? await ensureFreshToken() : null;
  const res = await call(DocumentsApiError, BASE + path, {
    cache: 'no-store',
    ...init,
    headers: {
      'Content-Type': 'application/json',
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
      ...(init?.headers ?? {}),
    },
  });
  if (res.status === 204) return undefined as T;
  const text = await res.text();
  return (text ? JSON.parse(text) : undefined) as T;
}

export function requestUploadUrl(input: UploadUrlInput): Promise<UploadUrlResponse> {
  return request('/upload-url', { method: 'POST', body: JSON.stringify(input) });
}

export function confirmAttachment(
  processInstanceId: string,
  body: AttachmentRegisterInput,
): Promise<AttachmentResponse> {
  return request(`/${encodeURIComponent(processInstanceId)}/attachments`, {
    method: 'POST',
    body: JSON.stringify(body),
  });
}

export function listAttachments(processInstanceId: string): Promise<DocumentEntry[]> {
  return request(`/${encodeURIComponent(processInstanceId)}`);
}

/** Of every case the caller started, newest first. */
export function listMyDocuments(): Promise<CaseDocumentEntry[]> {
  return request('/mine');
}

export function getDownloadUrl(attachmentId: string): Promise<DownloadUrlResponse> {
  return request(`/attachments/${encodeURIComponent(attachmentId)}/download-url`);
}

/**
 * Sends exactly the `headers` the URL is signed for. Uses XMLHttpRequest, because `fetch` reports
 * no upload progress (`onProgress`, 0 to 1).
 */
export function uploadToPresigned(
  url: string,
  headers: Record<string, string>,
  file: File,
  onProgress?: (fraction: number) => void,
): Promise<void> {
  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest();
    xhr.open('PUT', url, true);
    for (const [k, v] of Object.entries(headers)) {
      xhr.setRequestHeader(k, v);
    }
    if (onProgress) {
      xhr.upload.onprogress = (ev) => {
        if (ev.lengthComputable) onProgress(ev.loaded / ev.total);
      };
    }
    xhr.onload = () => {
      if (xhr.status >= 200 && xhr.status < 300) {
        if (onProgress) onProgress(1);
        resolve();
      } else {
        reject(
          new DocumentsApiError({
            httpStatus: xhr.status,
            serverMessage: `RustFS PUT failed (${xhr.status}): ${xhr.responseText || xhr.statusText}`,
          }),
        );
      }
    };
    xhr.onerror = () => {
      reject(
        new DocumentsApiError({
          httpStatus: 0,
          serverMessage: 'Upload to RustFS failed at the network layer.',
        }),
      );
    };
    xhr.send(file);
  });
}

/** The catalog text, else the core text, else the category itself. */
export function documentLabel(t: TFunction, category: DocumentCategory): string {
  return t(`catalog:documents.${category}`, {
    defaultValue: t(`components:documents.categories.${category}`, { defaultValue: category }),
  });
}

/** Made by the system, not uploaded. */
export function isGenerated(category: DocumentCategory): boolean {
  return category.startsWith('generated-');
}
