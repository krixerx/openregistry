import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useNavigate } from 'react-router';
import { useTranslation } from 'react-i18next';
import { catalog } from '../pack/catalog';
import { ArrowRight } from 'lucide-react';
import type { ProcessDefinition } from '../api/camundaClient';
import { startCase } from '../api/formsApi';
import { firstTaskId } from '../api/firstTask';
import { listServices } from '../api/servicesApi';
import { useAuth } from '../auth/AuthProvider';
import { CATEGORIES, categoryOf } from '../services/categories';
import { CategoryIcon } from '../services/CategoryIcon';
import { translateBackendName } from '../i18n/backendNames';
import { failureText, type Failure } from '../i18n/errorText';

/**
 * PartA landing: the list of live services and nothing else, so an applicant
 * sees what they can start the moment the page opens. Anonymous browsing is
 * allowed; starting a service still routes through Keycloak.
 */
export default function ServicesPage() {
  const { t } = useTranslation('services');
  const navigate = useNavigate();
  const { authenticated, login } = useAuth();

  const [services, setServices] = useState<ProcessDefinition[]>([]);
  const [loading, setLoading] = useState(true);
  const [failure, setFailure] = useState<Failure | null>(null);
  const error = failureText(t, failure);
  const [startingKey, setStartingKey] = useState<string | null>(null);

  const load = useCallback(async () => {
    setLoading(true);
    setFailure(null);
    try {
      setServices(await listServices());
    } catch (e) {
      setFailure({ action: 'loadServices', cause: e });
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    load();
  }, [load]);

  const unmounted = useRef(false);
  useEffect(() => {
    unmounted.current = false;
    return () => {
      unmounted.current = true;
    };
  }, []);

  // Catalog order: by topic, then in engine order within a topic.
  const ordered = useMemo(
    () => CATEGORIES.flatMap((c) => services.filter((s) => categoryOf(s.key) === c.id)),
    [services],
  );

  const infoKeys = useMemo(() => new Set(Object.keys(catalog()?.services ?? {})), []);
  // Summaries come from the service pack's catalog texts; unknown services get none.
  const summary = (key: string) => (infoKeys.has(key) ? t(`catalog:services.${key}.summary`) : '');

  async function startService(key: string) {
    if (!authenticated) {
      login();
      return;
    }
    setStartingKey(key);
    setFailure(null);
    try {
      const instance = await startCase(key);
      const taskId = await firstTaskId(instance.id, () => unmounted.current);
      if (unmounted.current) return;
      navigate(taskId ? `/tasks/${taskId}` : '/my-processes');
    } catch (e) {
      setFailure({ action: 'startService', cause: e });
      setStartingKey(null);
    }
  }

  return (
    <div className="landing">
      <h1 className="landing-title">{t('heading')}</h1>

      {catalog() === null && <p className="form-error">{t('noPack')}</p>}
      {error && <p className="form-error">{error}</p>}
      {loading && !error && <p className="muted">{t('loading')}</p>}
      {!loading && !error && ordered.length === 0 && <p className="muted">{t('empty')}</p>}

      {ordered.length > 0 && (
        <ul className="svc-list">
          {ordered.map((s) => {
            const cat = categoryOf(s.key);
            const text = summary(s.key);
            return (
              <li key={s.id} className="svc-row">
                <span className={`svc-icon cat-${cat}`} aria-hidden="true">
                  <CategoryIcon id={cat} size={18} />
                </span>
                <span className="svc-main">
                  <strong>{s.name ? translateBackendName(t, s.name) : s.key}</strong>
                  {text && <span className="svc-sub">{text}</span>}
                </span>
                <button
                  type="button"
                  className="btn"
                  onClick={() => startService(s.key)}
                  disabled={startingKey !== null}
                >
                  {startingKey === s.key
                    ? t('starting')
                    : authenticated
                      ? t('start')
                      : t('signInToStart')}
                  <ArrowRight aria-hidden="true" />
                </button>
              </li>
            );
          })}
        </ul>
      )}
    </div>
  );
}
