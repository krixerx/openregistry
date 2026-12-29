import { resolve } from 'node:path';

export const REPO_ROOT = resolve(__dirname, '../../..');
export const CONTENT = resolve(REPO_ROOT, 'frontend/public/content');
export const BRANDING = resolve(REPO_ROOT, 'frontend/public/branding');
export const SPECS = resolve(REPO_ROOT, 'docs/business/services');
export const PROCESSES = resolve(REPO_ROOT, 'cib7/src/main/resources/processes');
export const DOCUMENTS_JSON = resolve(
  REPO_ROOT,
  'document-service/src/main/resources/documents.json',
);
