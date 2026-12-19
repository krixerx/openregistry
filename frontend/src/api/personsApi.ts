import i18n from '../i18n';
import { keycloak, ensureFreshToken } from '../auth/keycloak';
import { ApiError, call } from './apiError';

/** A refusal from the back-office person and case endpoints, or no answer from them. */
export class BackofficeError extends ApiError {}

export type ContactKind = 'mobile' | 'phone' | 'email';
export type ContactRelation = 'self' | 'relative' | 'representative' | 'other';

export const CONTACT_KINDS: ContactKind[] = ['mobile', 'phone', 'email'];
export const CONTACT_RELATIONS: ContactRelation[] = ['self', 'relative', 'representative', 'other'];

export interface Contact {
  kind: ContactKind;
  value: string;
  relation: ContactRelation;
  /** The other person's name; null for the person's own contact. */
  name: string | null;
  primary: boolean | null;
}

export interface Person {
  id: string;
  personalCode: string;
  givenName: string;
  familyName: string;
  contacts: Contact[];
}

export interface PersonInput {
  givenName: string;
  familyName: string;
  contacts: Contact[];
}

async function send<T>(method: string, path: string, body: unknown): Promise<T> {
  const token = keycloak.authenticated ? await ensureFreshToken() : null;
  const res = await call(
    BackofficeError,
    path,
    {
      method,
      cache: 'no-store',
      headers: {
        'Content-Type': 'application/json',
        'Accept-Language': i18n.resolvedLanguage ?? i18n.language,
        ...(token ? { Authorization: `Bearer ${token}` } : {}),
      },
      body: JSON.stringify(body),
    },
    (e) => `back office unavailable (${e.httpStatus})`,
  );
  return (await res.json()) as T;
}

/** Rejects with a `person_not_found` error when the registry has no such person. */
export function searchPerson(personalCode: string): Promise<Person> {
  return send('POST', '/api/backoffice/persons/search', { personalCode });
}

export function createPerson(personalCode: string, input: PersonInput): Promise<Person> {
  return send('POST', '/api/backoffice/persons', { personalCode, ...input });
}

export function updatePerson(id: string, input: PersonInput): Promise<Person> {
  return send('PUT', `/api/backoffice/persons/${encodeURIComponent(id)}`, input);
}

/** Starts a case for the person; the backend answers `missing_contacts` when a primary email or phone is absent. */
export function startAssistedCase(
  serviceKey: string,
  personalCode: string,
): Promise<{ processInstanceId: string; owner: string }> {
  return send('POST', '/api/backoffice/cases', { serviceKey, personalCode });
}

/** The primary contact of a kind, if the person has one. */
export function primaryOf(contacts: Contact[], kinds: ContactKind[]): Contact | undefined {
  return contacts.find((c) => c.primary === true && kinds.includes(c.kind));
}

/** Which of the contacts a start needs are missing: a primary email and a primary mobile or phone. */
export function missingContacts(contacts: Contact[]): ('email' | 'phone')[] {
  const missing: ('email' | 'phone')[] = [];
  if (!primaryOf(contacts, ['email'])) missing.push('email');
  if (!primaryOf(contacts, ['mobile', 'phone'])) missing.push('phone');
  return missing;
}
