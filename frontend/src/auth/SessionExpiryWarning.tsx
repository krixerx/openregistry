import { useEffect, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { keycloak } from './keycloak';

/** How long before the end it shows, in seconds. */
export const WARN_SECONDS = 300;

/** Until the session can no longer be renewed; null without a refresh token. */
export function secondsLeft(): number | null {
  const exp = keycloak.refreshTokenParsed?.exp;
  if (!exp) return null;
  return exp - Math.ceil(Date.now() / 1000) + (keycloak.timeSkew ?? 0);
}

export function clock(seconds: number): string {
  const s = Math.max(0, seconds);
  return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`;
}

/**
 * Warns before the session ends, counts down and offers to continue it. Forms are saved as drafts,
 * so nothing is lost at the end.
 */
export default function SessionExpiryWarning({ onSignIn }: { onSignIn: () => void }) {
  const { t } = useTranslation('components');
  const [left, setLeft] = useState<number | null>(secondsLeft);
  const [refused, setRefused] = useState(false);

  useEffect(() => {
    const id = window.setInterval(() => setLeft(secondsLeft()), 1000);
    return () => window.clearInterval(id);
  }, []);

  if (left === null || left > WARN_SECONDS) return null;

  async function renew() {
    setRefused(false);
    try {
      await keycloak.updateToken(-1);
      const again = secondsLeft();
      setLeft(again);
      if (again !== null && again <= WARN_SECONDS) setRefused(true);
    } catch {
      setRefused(true);
    }
  }

  const ended = left <= 0;
  return (
    <div className="session-warning" role="region" aria-label={t('session.title')}>
      <div className="session-warning-text">
        <strong aria-live="assertive">{ended ? t('session.ended') : t('session.title')}</strong>
        <p>{ended ? t('session.endedHint') : t('session.expiresIn', { time: clock(left) })}</p>
        {refused && !ended && <p className="form-error">{t('session.cannotExtend')}</p>}
      </div>
      {ended ? (
        <button type="button" className="btn btn-primary" onClick={onSignIn}>
          {t('session.signIn')}
        </button>
      ) : (
        <button type="button" className="btn btn-primary" onClick={() => void renew()}>
          {t('session.continue')}
        </button>
      )}
    </div>
  );
}
