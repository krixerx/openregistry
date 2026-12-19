import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { useSearchParams } from 'react-router';
import { useTranslation } from 'react-i18next';
import {
  CONTACT_KINDS,
  CONTACT_RELATIONS,
  BackofficeError,
  createPerson,
  searchPerson,
  updatePerson,
  type Contact,
  type Person,
  type PersonInput,
} from '../api/personsApi';
import { failureText, type Failure } from '../i18n/errorText';

const EMPTY_CONTACT: Contact = {
  kind: 'mobile',
  value: '',
  relation: 'self',
  name: null,
  primary: false,
};

interface PersonFormProps {
  initial: Pick<PersonInput, 'givenName' | 'familyName' | 'contacts'>;
  submitLabel: string;
  busy: boolean;
  onSubmit: (input: PersonInput) => void;
}

/** Names and contacts of one person; the rows keep their own state, the parent keys the form per person. */
function PersonForm({ initial, submitLabel, busy, onSubmit }: PersonFormProps) {
  const { t } = useTranslation('persons');
  const [givenName, setGivenName] = useState(initial.givenName);
  const [familyName, setFamilyName] = useState(initial.familyName);
  const [contacts, setContacts] = useState<Contact[]>(initial.contacts);

  const change = (i: number, patch: Partial<Contact>) =>
    setContacts((list) => list.map((c, j) => (j === i ? { ...c, ...patch } : c)));

  function submit(e: FormEvent) {
    e.preventDefault();
    onSubmit({
      givenName: givenName.trim(),
      familyName: familyName.trim(),
      contacts: contacts.map((c) => ({
        ...c,
        value: c.value.trim(),
        name: c.relation === 'self' ? null : c.name?.trim() || null,
        primary: c.primary === true,
      })),
    });
  }

  return (
    <form className="form" onSubmit={submit}>
      <label className="field">
        <span className="field-label">{t('givenName')}</span>
        <input
          className="field-input"
          value={givenName}
          onChange={(e) => setGivenName(e.target.value)}
        />
      </label>
      <label className="field">
        <span className="field-label">{t('familyName')}</span>
        <input
          className="field-input"
          value={familyName}
          onChange={(e) => setFamilyName(e.target.value)}
        />
      </label>

      <h2 className="card-subtitle">{t('contacts.title')}</h2>
      {contacts.length === 0 && <p className="muted">{t('contacts.none')}</p>}
      {contacts.map((c, i) => (
        <fieldset className="contact-row" key={i}>
          <legend className="sr-only">{t('contacts.row', { n: i + 1 })}</legend>
          <label className="field">
            <span className="field-label">{t('contacts.kind')}</span>
            <select
              className="field-input"
              value={c.kind}
              onChange={(e) => change(i, { kind: e.target.value as Contact['kind'] })}
            >
              {CONTACT_KINDS.map((k) => (
                <option key={k} value={k}>
                  {t(`kind.${k}`)}
                </option>
              ))}
            </select>
          </label>
          <label className="field">
            <span className="field-label">{t('contacts.value')}</span>
            <input
              className="field-input"
              value={c.value}
              onChange={(e) => change(i, { value: e.target.value })}
            />
          </label>
          <label className="field">
            <span className="field-label">{t('contacts.relation')}</span>
            <select
              className="field-input"
              value={c.relation}
              onChange={(e) => change(i, { relation: e.target.value as Contact['relation'] })}
            >
              {CONTACT_RELATIONS.map((r) => (
                <option key={r} value={r}>
                  {t(`relation.${r}`)}
                </option>
              ))}
            </select>
          </label>
          {c.relation !== 'self' && (
            <label className="field">
              <span className="field-label">{t('contacts.name')}</span>
              <input
                className="field-input"
                value={c.name ?? ''}
                onChange={(e) => change(i, { name: e.target.value })}
              />
            </label>
          )}
          <label className="field-checkbox">
            <input
              type="checkbox"
              checked={c.primary === true}
              onChange={(e) => change(i, { primary: e.target.checked })}
            />{' '}
            {t('contacts.primary')}
          </label>
          <button
            type="button"
            className="btn btn-small"
            onClick={() => setContacts((list) => list.filter((_, j) => j !== i))}
          >
            {t('contacts.remove')}
          </button>
        </fieldset>
      ))}
      <p>
        <button
          type="button"
          className="btn btn-small"
          onClick={() => setContacts((list) => [...list, { ...EMPTY_CONTACT }])}
        >
          {t('contacts.add')}
        </button>
      </p>

      <div className="form-actions">
        <button type="submit" className="btn btn-primary" disabled={busy}>
          {busy ? t('common:feedback.saving') : submitLabel}
        </button>
      </div>
    </form>
  );
}

/**
 * Civil-servant person registry page: find a person by personal code, create
 * one the registry lacks, or edit names and contacts. `?code=` runs the search
 * on arrival, so the start page can link here with the code prefilled.
 */
export default function PersonsPage() {
  const { t } = useTranslation('persons');
  const [params] = useSearchParams();
  const initialCode = params.get('code') ?? '';
  const [code, setCode] = useState(initialCode);
  const [person, setPerson] = useState<Person | null>(null);
  const [missingCode, setMissingCode] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [saved, setSaved] = useState(false);
  const [failure, setFailure] = useState<Failure | null>(null);
  const error = failureText(t, failure);

  const search = useCallback(async (value: string) => {
    setBusy(true);
    setFailure(null);
    setSaved(false);
    setPerson(null);
    setMissingCode(null);
    try {
      setPerson(await searchPerson(value));
    } catch (e) {
      if (e instanceof BackofficeError && e.backendCode === 'person_not_found') {
        setMissingCode(value.trim().toUpperCase());
      } else {
        setFailure({ action: 'searchPerson', cause: e });
      }
    } finally {
      setBusy(false);
    }
  }, []);

  useEffect(() => {
    if (initialCode) {
      setCode(initialCode);
      void search(initialCode);
    }
  }, [initialCode, search]);

  async function save(run: () => Promise<Person>) {
    setBusy(true);
    setFailure(null);
    setSaved(false);
    try {
      const result = await run();
      setPerson(result);
      setMissingCode(null);
      setSaved(true);
    } catch (e) {
      setFailure({ action: 'savePerson', cause: e });
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="card card-wide persons-page">
      <h1 className="card-title">{t('heading')}</h1>
      <form
        className="form"
        onSubmit={(e) => {
          e.preventDefault();
          void search(code);
        }}
      >
        <label className="field">
          <span className="field-label">{t('personalCode')}</span>
          <input
            className="field-input"
            value={code}
            onChange={(e) => setCode(e.target.value)}
            autoComplete="off"
          />
        </label>
        <div className="form-actions">
          <button type="submit" className="btn btn-primary" disabled={busy || !code.trim()}>
            {t('search')}
          </button>
        </div>
      </form>

      {error && <p className="form-error">{error}</p>}
      {saved && <p className="muted">{t('saved')}</p>}

      {missingCode && (
        <section>
          <p className="muted">{t('notFound', { code: missingCode })}</p>
          <h2 className="card-subtitle">{t('createHeading')}</h2>
          <PersonForm
            key={missingCode}
            initial={{ givenName: '', familyName: '', contacts: [] }}
            submitLabel={t('create')}
            busy={busy}
            onSubmit={(input) => save(() => createPerson(missingCode, input))}
          />
        </section>
      )}

      {person && (
        <section>
          <h2 className="card-subtitle">
            {person.givenName} {person.familyName} · <bdi>{person.personalCode}</bdi>
          </h2>
          <PersonForm
            key={person.id + JSON.stringify(person.contacts)}
            initial={person}
            submitLabel={t('common:actions.save')}
            busy={busy}
            onSubmit={(input) => save(() => updatePerson(person.id, input))}
          />
        </section>
      )}
    </div>
  );
}
