import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import {
  fetchAssignment,
  saveReviewer,
  setServiceAutomatic,
  type AssignmentOverview,
} from '../api/assignmentApi';
import { formatDateTime } from '../i18n/format';
import { failureText, type Failure } from '../i18n/errorText';

const MAX_OPEN_LIMIT = 500;

/**
 * Automatic reviewer assignment, for administrators: a switch per service, the settings of the
 * reviewers and the latest decisions.
 */
export default function AssignmentPage() {
  const { t } = useTranslation('assignment');
  const [overview, setOverview] = useState<AssignmentOverview | null>(null);
  const [failure, setFailure] = useState<Failure | null>(null);
  const [newUser, setNewUser] = useState('');

  const load = useCallback(async () => {
    try {
      setOverview(await fetchAssignment());
    } catch (cause) {
      setFailure({ action: 'loadAssignment', cause });
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  const save = async (change: () => Promise<void>): Promise<boolean> => {
    setFailure(null);
    try {
      await change();
    } catch (cause) {
      setFailure({ action: 'saveAssignment', cause });
      await load();
      return false;
    }
    await load();
    return true;
  };

  const error = failureText(t, failure);
  const errorLine = error && <p className="form-error">{error}</p>;

  if (!overview) {
    return (
      <div className="card card-wide assignment-page">
        <h1 className="card-title">{t('heading')}</h1>
        {errorLine}
      </div>
    );
  }

  const serviceName = (key: string | null) =>
    key ? (overview.services.find((s) => s.key === key)?.name ?? key) : '';

  const saveMax = (username: string, available: boolean, current: number, raw: string) => {
    const value = Number(raw);
    if (!Number.isInteger(value) || value < 1 || value > MAX_OPEN_LIMIT || value === current) {
      return load();
    }
    return save(() => saveReviewer(username, { available, maxOpen: value }));
  };

  const add = async (e: FormEvent) => {
    e.preventDefault();
    const username = newUser.trim();
    if (!username) return;
    const ok = await save(() =>
      saveReviewer(username, { available: true, maxOpen: overview.defaultMaxOpen }),
    );
    if (ok) setNewUser('');
  };

  return (
    <div className="card card-wide assignment-page">
      <h1 className="card-title">{t('heading')}</h1>
      {errorLine}

      <section className="assignment-section">
        <h2>{t('services.heading')}</h2>
        {overview.services.length === 0 ? (
          <p className="muted">{t('services.none')}</p>
        ) : (
          <div className="stats-table-wrap">
            <table className="stats-table">
              <thead>
                <tr>
                  <th scope="col">{t('services.service')}</th>
                  <th scope="col">{t('services.mode')}</th>
                </tr>
              </thead>
              <tbody>
                {overview.services.map((s) => (
                  <tr key={s.key}>
                    <th scope="row">{s.name ?? s.key}</th>
                    <td>
                      <label className="assignment-switch">
                        <input
                          type="checkbox"
                          role="switch"
                          checked={s.automatic}
                          aria-label={t('services.switch', { service: s.name ?? s.key })}
                          onChange={(e) =>
                            void save(() => setServiceAutomatic(s.key, e.target.checked))
                          }
                        />
                        <span>{t(s.automatic ? 'services.automatic' : 'services.manual')}</span>
                      </label>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </section>

      <section className="assignment-section">
        <h2>{t('reviewers.heading')}</h2>
        <p className="muted">{t('reviewers.explain', { group: overview.reviewerGroup })}</p>
        {overview.reviewers.length === 0 ? (
          <p className="muted">{t('reviewers.none')}</p>
        ) : (
          <div className="stats-table-wrap">
            <table className="stats-table">
              <thead>
                <tr>
                  <th scope="col">{t('reviewers.username')}</th>
                  <th scope="col">{t('reviewers.available')}</th>
                  <th scope="col">{t('reviewers.maxOpen')}</th>
                  <th scope="col" className="num">
                    {t('reviewers.openTasks')}
                  </th>
                  <th scope="col" className="num">
                    {t('reviewers.done', { days: overview.windowDays })}
                  </th>
                </tr>
              </thead>
              <tbody>
                {overview.reviewers.map((r) => (
                  <tr key={r.username}>
                    <th scope="row">
                      {r.username}
                      {!r.configured && (
                        <span className="muted assignment-note">
                          {' '}
                          {t('reviewers.unconfigured')}
                        </span>
                      )}
                    </th>
                    <td>
                      <input
                        type="checkbox"
                        role="switch"
                        checked={r.available}
                        aria-label={t('reviewers.availableSwitch', { username: r.username })}
                        onChange={(e) =>
                          void save(() =>
                            saveReviewer(r.username, {
                              available: e.target.checked,
                              maxOpen: r.maxOpen,
                            }),
                          )
                        }
                      />
                    </td>
                    <td>
                      <input
                        key={`${r.username}:${r.maxOpen}`}
                        type="number"
                        className="field-input assignment-max"
                        min={1}
                        max={MAX_OPEN_LIMIT}
                        defaultValue={r.maxOpen}
                        aria-label={t('reviewers.maxOpenInput', { username: r.username })}
                        onBlur={(e) =>
                          void saveMax(r.username, r.available, r.maxOpen, e.target.value)
                        }
                        onKeyDown={(e) => {
                          if (e.key === 'Enter') e.currentTarget.blur();
                        }}
                      />
                    </td>
                    <td className="num">{r.openTasks}</td>
                    <td className="num">{r.completedInWindow}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}

        <form className="assignment-add" onSubmit={(e) => void add(e)}>
          <label className="field">
            <span className="field-label">{t('add.heading')}</span>
            <input
              className="field-input"
              value={newUser}
              onChange={(e) => setNewUser(e.target.value)}
              aria-label={t('add.username')}
              placeholder={t('add.username')}
              dir="ltr"
            />
          </label>
          <button type="submit" className="btn btn-primary" disabled={!newUser.trim()}>
            {t('add.submit')}
          </button>
        </form>
      </section>

      <section className="assignment-section">
        <h2>{t('decisions.heading')}</h2>
        {overview.recent.length === 0 ? (
          <p className="muted">{t('decisions.none')}</p>
        ) : (
          <div className="stats-table-wrap">
            <table className="stats-table">
              <thead>
                <tr>
                  <th scope="col">{t('decisions.time')}</th>
                  <th scope="col">{t('decisions.case')}</th>
                  <th scope="col">{t('decisions.service')}</th>
                  <th scope="col">{t('decisions.task')}</th>
                  <th scope="col">{t('decisions.assignee')}</th>
                  <th scope="col">{t('decisions.reason')}</th>
                </tr>
              </thead>
              <tbody>
                {overview.recent.map((d) => (
                  <tr key={d.stepId}>
                    <td className="nowrap">{formatDateTime(d.decidedAt)}</td>
                    <td>{d.caseNumber ?? d.processInstanceId}</td>
                    <td>{serviceName(d.serviceKey)}</td>
                    <td>{d.taskName ?? ''}</td>
                    <td>{d.assignee ?? t('decisions.leftWithGroup')}</td>
                    <td dir="ltr">{d.reason}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </section>
    </div>
  );
}
