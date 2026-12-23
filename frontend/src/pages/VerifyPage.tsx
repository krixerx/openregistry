import { useCallback, useEffect, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Ban, CircleCheck } from 'lucide-react';
import { useParams } from 'react-router';
import {
  CertificateError,
  verifyCertificate,
  type PublicCertificate,
} from '../api/certificatesApi';
import Rosette from '../components/Rosette';
import { failureText, type Failure } from '../i18n/errorText';
import { formatDay } from '../i18n/format';
import { issuerOf } from '../pack/catalog';
import { categoryOf } from '../services/categories';

type Check =
  | { state: 'loading' }
  | { state: 'found'; certificate: PublicCertificate }
  | { state: 'unknown' }
  | { state: 'unavailable'; failure: Failure };

/** Anything else cannot be a token, and `.` segments would change the path asked for. */
const TOKEN = /^[A-Za-z0-9_-]{22}$/;

/** A 4xx reason ("not found", "no permission") would read as an answer about the certificate. */
function outage(cause: unknown): Failure {
  const answered = cause instanceof CertificateError && cause.httpStatus < 500;
  return {
    action: 'checkCertificate',
    cause,
    overrides: answered && cause.httpStatus > 0 ? ['errors:unavailable'] : [],
  };
}

/**
 * The public page a certificate's QR code opens (`/verify/:token`): what the register holds for
 * that link, to compare with the paper. No sign-in; the unguessable token is the credential.
 */
export default function VerifyPage() {
  const { token = '' } = useParams<{ token: string }>();
  return <CertificateCheck key={token} token={token} />;
}

function CertificateCheck({ token }: { token: string }) {
  const { t } = useTranslation('verify');
  const [check, setCheck] = useState<Check>({ state: 'loading' });

  const load = useCallback(async () => {
    setCheck({ state: 'loading' });
    if (!TOKEN.test(token)) {
      setCheck({ state: 'unknown' });
      return;
    }
    try {
      setCheck({ state: 'found', certificate: await verifyCertificate(token) });
    } catch (e) {
      // Only the register's own answer may say "not there"; a stray 404 is an outage.
      setCheck(
        e instanceof CertificateError && e.httpStatus === 404 && e.backendCode === 'not_found'
          ? { state: 'unknown' }
          : { state: 'unavailable', failure: outage(e) },
      );
    }
  }, [token]);

  useEffect(() => {
    void load();
  }, [load]);

  if (check.state === 'found') return <CertificateSheet certificate={check.certificate} />;

  return (
    <div className="verify-page">
      <div className="verify-sheet verify-notice">
        {check.state === 'loading' && (
          <p className="muted" role="status">
            {t('loading')}
          </p>
        )}
        {check.state === 'unknown' && (
          <>
            <h1 className="verify-notice-title">{t('unknown.title')}</h1>
            <p>{t('unknown.body')}</p>
          </>
        )}
        {check.state === 'unavailable' && (
          <>
            <h1 className="verify-notice-title">{t('unavailable.title')}</h1>
            <p className="form-error">{failureText(t, check.failure)}</p>
            <button type="button" className="btn btn-primary" onClick={() => void load()}>
              {t('unavailable.retry')}
            </button>
          </>
        )}
      </div>
    </div>
  );
}

function CertificateSheet({ certificate }: { certificate: PublicCertificate }) {
  const { t } = useTranslation('verify');
  const { status, serviceKey, number, subject, issuedOn, withdrawnOn, rosetteSeed } = certificate;
  const valid = status === 'valid';
  const issuer = issuerOf(serviceKey);
  const Icon = valid ? CircleCheck : Ban;

  return (
    <div className="verify-page">
      <article className={`verify-sheet cat-${categoryOf(serviceKey)} ${status}`}>
        <header className="verify-issuer">
          {issuer && (
            <p className="verify-authority">
              <strong>{t(`catalog:issuers.${issuer.id}.name`)}</strong>
              <span>{t(`catalog:issuers.${issuer.id}.sub`)}</span>
            </p>
          )}
          <p className="verify-kind">
            {t(`catalog:certificates.${serviceKey}`, { defaultValue: t('certificate') })}
          </p>
        </header>

        <div className="verify-status">
          <Icon size={40} aria-hidden="true" />
          <div>
            <h1>{t(`status.${status}`)}</h1>
            {!valid && withdrawnOn && <p>{t('withdrawnNote', { date: formatDay(withdrawnOn) })}</p>}
          </div>
        </div>

        <div className="verify-body">
          <figure className="verify-seal">
            <Rosette
              seed={rosetteSeed}
              category={categoryOf(serviceKey)}
              done={valid ? undefined : 0}
              sealed={valid}
              icon={false}
              label={t(`rosette.${status}`)}
            />
            <figcaption>{t('rosette.note')}</figcaption>
          </figure>

          <section className="verify-details" aria-labelledby="verify-compare">
            <h2 id="verify-compare">{t('compare.title')}</h2>
            <p>{t('compare.body')}</p>
            <dl>
              <div>
                <dt>{t('details.number')}</dt>
                <dd>
                  <bdi className="mono">{number}</bdi>
                </dd>
              </div>
              <div>
                <dt>{t('details.subject')}</dt>
                <dd>
                  <bdi>{subject}</bdi>
                </dd>
              </div>
              <div>
                <dt>{t('details.issuedOn')}</dt>
                <dd>{formatDay(issuedOn)}</dd>
              </div>
              {!valid && withdrawnOn && (
                <div>
                  <dt>{t('details.withdrawnOn')}</dt>
                  <dd>{formatDay(withdrawnOn)}</dd>
                </div>
              )}
            </dl>
          </section>
        </div>
      </article>
    </div>
  );
}
