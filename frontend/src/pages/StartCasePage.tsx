import { useEffect, useRef, useState, type FormEvent } from 'react';
import { Link, useNavigate } from 'react-router';
import { useTranslation } from 'react-i18next';
import { listTasksByInstance, type ProcessDefinition } from '../api/camundaClient';
import { listServices } from '../api/servicesApi';
import {
  BackofficeError,
  missingContacts,
  searchPerson,
  startAssistedCase,
  type Person,
} from '../api/personsApi';
import ContactList from '../components/ContactList';
import { translateBackendName } from '../i18n/backendNames';
import { failureText, type Failure } from '../i18n/errorText';

/**
 * The start event creates the applicant task synchronously, so the first
 * lookup normally finds it; the retries are a safeguard.
 */
async function firstTaskId(
  processInstanceId: string,
  cancelled: () => boolean,
): Promise<string | null> {
  const attempts = 6;
  for (let attempt = 1; attempt <= attempts; attempt++) {
    const tasks = await listTasksByInstance(processInstanceId);
    if (tasks.length > 0) return tasks[0].id;
    if (attempt === attempts || cancelled()) break;
    await new Promise((resolve) => setTimeout(resolve, 500));
  }
  return null;
}

/**
 * Civil-servant start page: pick a service and a person, check the person's
 * contacts and start the case for them; opens the first task on success.
 */
export default function StartCasePage() {
  const { t } = useTranslation('start-case');
  const navigate = useNavigate();
  const [services, setServices] = useState<ProcessDefinition[]>([]);
  const [serviceKey, setServiceKey] = useState('');
  const [code, setCode] = useState('');
  const [person, setPerson] = useState<Person | null>(null);
  const [busy, setBusy] = useState(false);
  const [staleContacts, setStaleContacts] = useState(false);
  const [failure, setFailure] = useState<Failure | null>(null);
  const [servicesFailure, setServicesFailure] = useState<Failure | null>(null);
  const [started, setStarted] = useState(false);
  const unmounted = useRef(false);
  const error = failureText(t, failure);
  const servicesError = failureText(t, servicesFailure);

  useEffect(() => {
    unmounted.current = false;
    listServices()
      .then(setServices)
      .catch((e) => setServicesFailure({ action: 'loadServices', cause: e }));
    return () => {
      unmounted.current = true;
    };
  }, []);

  async function search(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setFailure(null);
    setPerson(null);
    setStaleContacts(false);
    try {
      setPerson(await searchPerson(code));
    } catch (err) {
      setFailure({ action: 'searchPerson', cause: err });
    } finally {
      setBusy(false);
    }
  }

  async function start() {
    if (!person) return;
    setBusy(true);
    setFailure(null);
    setStaleContacts(false);
    let processInstanceId: string;
    try {
      processInstanceId = (await startAssistedCase(serviceKey, person.personalCode))
        .processInstanceId;
    } catch (err) {
      setStaleContacts(err instanceof BackofficeError && err.backendCode === 'missing_contacts');
      setFailure({ action: 'startAssistedCase', cause: err });
      setBusy(false);
      return;
    }
    setStarted(true);
    let taskId: string | null = null;
    try {
      taskId = await firstTaskId(processInstanceId, () => unmounted.current);
    } catch {
      // The case exists; the worklist opens on it instead.
    }
    if (unmounted.current) return;
    navigate(taskId ? `/tasks/${taskId}` : `/?case=${encodeURIComponent(processInstanceId)}`);
  }

  const missing = person ? missingContacts(person.contacts) : [];

  return (
    <div className="card card-wide persons-page">
      <h1 className="card-title">{t('heading')}</h1>

      <label className="field">
        <span className="field-label">{t('service')}</span>
        <select
          className={`field-input${serviceKey ? '' : ' field-select-empty'}`}
          value={serviceKey}
          onChange={(e) => setServiceKey(e.target.value)}
        >
          <option value="">{t('pickService')}</option>
          {services.map((s) => (
            <option key={s.id} value={s.key}>
              {s.name ? translateBackendName(t, s.name) : s.key}
            </option>
          ))}
        </select>
      </label>

      <form className="form" onSubmit={search}>
        <label className="field">
          <span className="field-label">{t('personalCode')}</span>
          <input
            className="field-input"
            value={code}
            onChange={(e) => {
              setCode(e.target.value);
              setPerson(null);
            }}
            autoComplete="off"
          />
        </label>
        <div className="form-actions">
          <button type="submit" className="btn" disabled={busy || !code.trim()}>
            {t('search')}
          </button>
        </div>
      </form>

      {servicesError && <p className="form-error">{servicesError}</p>}
      {error && <p className="form-error">{error}</p>}

      {person && (
        <section>
          <h2 className="card-subtitle">
            {person.givenName} {person.familyName} · <bdi>{person.personalCode}</bdi>
          </h2>
          <ContactList contacts={person.contacts} />
          {missing.length > 0 && (
            <p className="form-error">
              {t('missing', { what: missing.map((m) => t(`missingKind.${m}`)).join(', ') })}
            </p>
          )}
          {(missing.length > 0 || staleContacts) && (
            <p>
              <Link to={`/persons?code=${encodeURIComponent(person.personalCode)}`}>
                {t('fixContacts')}
              </Link>
            </p>
          )}
        </section>
      )}

      <div className="form-actions">
        <button
          type="button"
          className="btn btn-primary"
          disabled={busy || started || !serviceKey || !person || missing.length > 0}
          onClick={start}
        >
          {t('start')}
        </button>
      </div>
    </div>
  );
}
