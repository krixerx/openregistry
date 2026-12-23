import { useCallback, useEffect, useState } from 'react';
import { useTranslation } from 'react-i18next';
import {
  CertificateError,
  getCaseCertificate,
  withdrawCertificate,
  type CaseCertificate,
} from '../api/certificatesApi';
import { failureText, type Failure } from '../i18n/errorText';
import { formatDateTime, formatDay } from '../i18n/format';

const MAX_REASON = 500;

/**
 * The back office's view of a case's certificate, with its withdrawal. Draws nothing when the
 * case has issued none.
 */
export default function CertificateCard({ processInstanceId }: { processInstanceId: string }) {
  const { t } = useTranslation('components');
  const [certificate, setCertificate] = useState<CaseCertificate | null>(null);
  const [step, setStep] = useState<'closed' | 'reason' | 'confirm'>('closed');
  const [reason, setReason] = useState('');
  const [saving, setSaving] = useState(false);
  const [failure, setFailure] = useState<Failure | null>(null);
  const error = failureText(t, failure);

  const load = useCallback(async () => {
    try {
      setCertificate(await getCaseCertificate(processInstanceId));
    } catch (e) {
      setFailure({ action: 'loadCertificate', cause: e });
    }
  }, [processInstanceId]);

  useEffect(() => {
    void load();
  }, [load]);

  async function withdraw() {
    setSaving(true);
    setFailure(null);
    try {
      setCertificate(await withdrawCertificate(processInstanceId, reason.trim()));
      setStep('closed');
    } catch (e) {
      setFailure({ action: 'withdrawCertificate', cause: e });
      if (e instanceof CertificateError && e.backendCode === 'already_withdrawn') await load();
    } finally {
      setSaving(false);
    }
  }

  if (!certificate && !error) return null;
  const withdrawn = certificate?.status === 'withdrawn';

  return (
    <section
      className={`card certificate-card${withdrawn ? ' withdrawn' : ''}`}
      aria-labelledby="certificate-title"
    >
      <div className="card-head">
        <h2 className="card-title" id="certificate-title">
          {t('certificate.title')}
        </h2>
        {certificate && (
          <span className={`pill ${withdrawn ? 'pill-danger' : 'pill-ok'}`}>
            {t(`certificate.status.${certificate.status}`)}
          </span>
        )}
      </div>

      {certificate && (
        <dl className="certificate-facts">
          <dt>{t('certificate.number')}</dt>
          <dd>
            <bdi className="mono">{certificate.number}</bdi>
          </dd>
          <dt>{t('certificate.subject')}</dt>
          <dd>
            <bdi>{certificate.subject}</bdi>
          </dd>
          <dt>{t('certificate.issuedOn')}</dt>
          <dd>{formatDay(certificate.issuedOn)}</dd>
          {withdrawn && certificate.withdrawnAt && (
            <>
              <dt>{t('certificate.withdrawnAt')}</dt>
              <dd>{formatDateTime(certificate.withdrawnAt)}</dd>
              <dt>{t('certificate.withdrawnBy')}</dt>
              <dd>
                <bdi>{certificate.withdrawnBy}</bdi>
              </dd>
              <dt>{t('certificate.reason')}</dt>
              <dd dir="auto">{certificate.withdrawnReason}</dd>
            </>
          )}
        </dl>
      )}

      {error && (
        <p className="form-error" role="alert">
          {error}
        </p>
      )}

      {certificate?.status === 'valid' && step === 'closed' && (
        <button type="button" className="btn" onClick={() => setStep('reason')}>
          {t('certificate.withdraw')}
        </button>
      )}

      {certificate?.status === 'valid' && step === 'reason' && (
        <form
          onSubmit={(e) => {
            e.preventDefault();
            if (reason.trim()) setStep('confirm');
          }}
        >
          <label className="field-label" htmlFor="certificate-reason">
            {t('certificate.reasonLabel')}
          </label>
          <textarea
            id="certificate-reason"
            className="field-input"
            rows={3}
            maxLength={MAX_REASON}
            value={reason}
            onChange={(e) => setReason(e.target.value)}
            aria-describedby="certificate-reason-hint"
            required
            autoFocus
          />
          <p className="field-hint" id="certificate-reason-hint">
            {t('certificate.reasonHint')}
          </p>
          <div className="certificate-actions">
            <button type="submit" className="btn btn-primary" disabled={!reason.trim()}>
              {t('common:actions.continue')}
            </button>
            <button type="button" className="btn btn-ghost" onClick={() => setStep('closed')}>
              {t('common:actions.cancel')}
            </button>
          </div>
        </form>
      )}

      {certificate?.status === 'valid' && step === 'confirm' && (
        <div className="certificate-confirm">
          <h3>{t('certificate.confirmTitle')}</h3>
          <p>{t('certificate.confirmBody')}</p>
          <blockquote dir="auto">{reason.trim()}</blockquote>
          <div className="certificate-actions">
            <button
              type="button"
              className="btn btn-danger"
              onClick={() => void withdraw()}
              disabled={saving}
            >
              {saving ? t('certificate.withdrawing') : t('certificate.withdraw')}
            </button>
            <button
              type="button"
              className="btn btn-ghost"
              onClick={() => setStep('reason')}
              disabled={saving}
              autoFocus
            >
              {t('common:actions.back')}
            </button>
          </div>
        </div>
      )}
    </section>
  );
}
