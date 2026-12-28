import { useCallback, useEffect, useState } from 'react';
import { Trans, useTranslation } from 'react-i18next';
import { ArrowRight, Check, Lock } from 'lucide-react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router';
import { checkout, getStatus, PaymentError, type PaymentStatus } from '../api/paymentsApi';
import { translateBackendName } from '../i18n/backendNames';
import { failureText, type Failure } from '../i18n/errorText';
import { formatCurrency } from '../i18n/format';
import { issuerOf } from '../pack/catalog';

/**
 * The pay page, opened from an email link. It only starts a checkout; back from the bank it asks
 * the backend until the provider's callback has made the fee paid (docs/security.md rule 4).
 */

const POLL_MS = 2000;
const POLL_LIMIT = 15;

export default function PayPage() {
  const { t } = useTranslation('pay');
  const { token } = useParams<{ token: string }>();
  const [searchParams] = useSearchParams();
  const navigate = useNavigate();
  const fromBank = searchParams.get('from') === 'bank';
  const [status, setStatus] = useState<PaymentStatus | null>(null);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState<{ code: string; failure: Failure } | null>(null);
  // Apart from the load error, which the next good read clears.
  const [payFailure, setPayFailure] = useState<Failure | null>(null);
  const errorText = failureText(t, payFailure ?? loadError?.failure ?? null);
  const [submitting, setSubmitting] = useState(false);
  const [polls, setPolls] = useState(0);

  const refresh = useCallback(async () => {
    if (!token) return;
    try {
      const s = await getStatus(token);
      setStatus(s);
      setLoadError(null);
    } catch (e) {
      setLoadError({
        code: e instanceof PaymentError ? e.code : 'network',
        failure: { action: 'loadPayment', cause: e },
      });
    } finally {
      setLoading(false);
    }
  }, [token]);

  useEffect(() => {
    refresh();
  }, [refresh]);

  // The callback may arrive just after the payer.
  useEffect(() => {
    if (!fromBank || status?.status !== 'pending' || polls >= POLL_LIMIT) return;
    const id = window.setTimeout(() => {
      setPolls((n) => n + 1);
      refresh();
    }, POLL_MS);
    return () => window.clearTimeout(id);
  }, [fromBank, status, polls, refresh]);

  async function handlePay() {
    if (!token) return;
    setSubmitting(true);
    setPayFailure(null);
    try {
      const session = await checkout(token);
      navigate(session.redirectUrl);
    } catch (e) {
      setPayFailure({ action: 'startCheckout', cause: e });
      if (e instanceof PaymentError) refresh();
      setSubmitting(false);
    }
  }

  if (loading) {
    return (
      <div className="pay-page">
        <div className="card">
          <p className="muted">{t('loading')}</p>
        </div>
      </div>
    );
  }

  if (!status) {
    return (
      <div className="pay-page">
        <div className="card">
          <h1 className="card-title">{t('linkCard.title')}</h1>
          <p className="form-error">
            {loadError?.code === 'unknown_link' || !loadError ? t('linkCard.unknown') : errorText}
          </p>
        </div>
      </div>
    );
  }

  const issuerInfo = issuerOf(status.processDefinitionKey);
  const issuer = issuerInfo ? t(`catalog:issuers.${issuerInfo.id}.name`) : '';
  const issuerSub = issuerInfo ? t(`catalog:issuers.${issuerInfo.id}.sub`) : '';
  const service = t(`catalog:services.${status.processDefinitionKey}.fee`, {
    defaultValue: status.serviceName,
  });

  if (status.status === 'paid') {
    return (
      <div className="pay-page">
        <div className="card pay-success">
          <div className="pay-success-icon" aria-hidden="true">
            <Check size={34} strokeWidth={2.5} />
          </div>
          <h1 className="card-title">{t('paid.title')}</h1>
          <p className="muted">
            <Trans
              t={t}
              i18nKey="paid.body"
              values={{ amount: formatCurrency(status.amount, status.currency), issuer }}
              components={{ strong: <strong /> }}
            />
          </p>
          <dl className="pay-summary">
            <div className="summary-row">
              <dt>{t('summary.reference')}</dt>
              <dd className="pay-mono">{status.reference}</dd>
            </div>
            <div className="summary-row">
              <dt>{t('summary.recipient')}</dt>
              <dd>{translateBackendName(t, status.recipient)}</dd>
            </div>
          </dl>
          {/* Without a sign-in this leads to the services page. */}
          <Link to="/my-processes" className="btn btn-primary pay-home">
            {t('paid.toMyCases')}
            <ArrowRight aria-hidden="true" />
          </Link>
        </div>
      </div>
    );
  }

  return (
    <div className="pay-page">
      <div className="card pay-card">
        <header className={`pay-header pay-header-${issuerInfo?.tone ?? 'primary'}`}>
          <div>
            <h1 className="pay-title">{t('header.title')}</h1>
            <p className="pay-subtitle">
              {issuer} · {issuerSub}
            </p>
          </div>
          <span className="pay-status">{t('header.awaitingPayment')}</span>
        </header>

        <div className="pay-grid">
          <section className="pay-summary-block">
            <h2 className="pay-section-title">{t('invoice.title')}</h2>
            <dl className="pay-summary">
              <div className="summary-row">
                <dt>{t('summary.for')}</dt>
                <dd>{service}</dd>
              </div>
              <div className="summary-row">
                <dt>{t('summary.recipient')}</dt>
                <dd>{translateBackendName(t, status.recipient)}</dd>
              </div>
              <div className="summary-row">
                <dt>{t('summary.reference')}</dt>
                <dd className="pay-mono">{status.reference}</dd>
              </div>
            </dl>
            <div className="pay-amount">
              <span className="pay-amount-label">{t('invoice.amountDue')}</span>
              <span className="pay-amount-value">
                {formatCurrency(status.amount, status.currency)}
              </span>
            </div>
          </section>

          <section className="pay-bank-block">
            <h2 className="pay-section-title">{t('bank.title')}</h2>
            <p className="field-hint">{t('bank.redirectHint')}</p>
            {fromBank && polls < POLL_LIMIT && (
              <p className="muted" role="status">
                {t('bank.waitingForBank')}
              </p>
            )}

            {errorText && <p className="form-error">{errorText}</p>}

            <div className="form-actions">
              <button
                type="button"
                className="btn btn-primary pay-confirm"
                onClick={handlePay}
                disabled={submitting}
              >
                <Lock aria-hidden="true" />
                {submitting
                  ? t('actions.redirecting')
                  : t('actions.pay', {
                      amount: formatCurrency(status.amount, status.currency),
                    })}
              </button>
            </div>
          </section>
        </div>
      </div>
    </div>
  );
}
