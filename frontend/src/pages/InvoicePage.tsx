import { useCallback, useEffect, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Download } from 'lucide-react';
import { useParams } from 'react-router';
import { getInvoice, getInvoiceDownload, InvoiceError, type InvoiceInfo } from '../api/invoicesApi';
import { failureText, type Failure } from '../i18n/errorText';
import { formatDate } from '../i18n/format';
import { issuerOf } from '../pack/catalog';

type View =
  | { state: 'loading' }
  | { state: 'found'; invoice: InvoiceInfo }
  | { state: 'unknown' }
  | { state: 'unavailable'; failure: Failure };

/** The signed form of docs/security.md rule 3; `.` or `..` would change the path of the request. */
const TOKEN = /^[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+$/;

/** A 404 of anything but the backend itself is an outage. */
function isUnknown(e: unknown): boolean {
  return e instanceof InvoiceError && e.httpStatus === 404 && e.backendCode === 'unknown_link';
}

/**
 * The page the invoice link in the email opens. Only the button downloads, so a mail scanner that
 * opens the link downloads nothing.
 */
export default function InvoicePage() {
  const { token = '' } = useParams<{ token: string }>();
  return <Invoice key={token} token={token} />;
}

function Invoice({ token }: { token: string }) {
  const { t } = useTranslation('invoice');
  const [view, setView] = useState<View>({ state: 'loading' });
  const [downloading, setDownloading] = useState(false);
  const [downloadFailure, setDownloadFailure] = useState<Failure | null>(null);

  const load = useCallback(async () => {
    setView({ state: 'loading' });
    if (!TOKEN.test(token)) {
      setView({ state: 'unknown' });
      return;
    }
    try {
      setView({ state: 'found', invoice: await getInvoice(token) });
    } catch (e) {
      setView(
        isUnknown(e)
          ? { state: 'unknown' }
          : { state: 'unavailable', failure: { action: 'loadInvoice', cause: e } },
      );
    }
  }, [token]);

  useEffect(() => {
    void load();
  }, [load]);

  async function handleDownload() {
    setDownloading(true);
    setDownloadFailure(null);
    try {
      // Not window.open, which phones block after an awaited call.
      window.location.assign(await getInvoiceDownload(token));
    } catch (e) {
      if (isUnknown(e)) setView({ state: 'unknown' });
      else setDownloadFailure({ action: 'downloadFile', cause: e });
    } finally {
      setDownloading(false);
    }
  }

  if (view.state === 'found') {
    const { processDefinitionKey, serviceName, filename, createdAt } = view.invoice;
    const issuer = issuerOf(processDefinitionKey);
    const error = failureText(t, downloadFailure);
    return (
      <div className="pay-page">
        <div className="card">
          <h1 className="card-title">{t('title')}</h1>
          <dl className="pay-summary">
            <div className="summary-row">
              <dt>{t('for')}</dt>
              <dd>
                {t(`catalog:services.${processDefinitionKey}.fee`, { defaultValue: serviceName })}
              </dd>
            </div>
            {issuer && (
              <div className="summary-row">
                <dt>{t('issuer')}</dt>
                <dd>{t(`catalog:issuers.${issuer.id}.name`)}</dd>
              </div>
            )}
            <div className="summary-row">
              <dt>{t('file')}</dt>
              <dd>
                <bdi>{filename}</bdi>
              </dd>
            </div>
            <div className="summary-row">
              <dt>{t('date')}</dt>
              <dd>{formatDate(createdAt)}</dd>
            </div>
          </dl>
          {error && <p className="form-error">{error}</p>}
          <div className="form-actions">
            <button
              type="button"
              className="btn btn-primary"
              onClick={() => void handleDownload()}
              disabled={downloading}
            >
              <Download aria-hidden="true" />
              {t('download')}
            </button>
          </div>
        </div>
      </div>
    );
  }

  return (
    <div className="pay-page">
      <div className="card">
        {view.state === 'loading' && (
          <p className="muted" role="status">
            {t('loading')}
          </p>
        )}
        {view.state === 'unknown' && (
          <>
            <h1 className="card-title">{t('unknown.title')}</h1>
            <p>{t('unknown.body')}</p>
          </>
        )}
        {view.state === 'unavailable' && (
          <>
            <h1 className="card-title">{t('unavailable.title')}</h1>
            <p className="form-error">{failureText(t, view.failure)}</p>
            <button type="button" className="btn btn-primary" onClick={() => void load()}>
              {t('unavailable.retry')}
            </button>
          </>
        )}
      </div>
    </div>
  );
}
