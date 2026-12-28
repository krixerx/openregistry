import { useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { failureText, type Failure } from '../i18n/errorText';
import { Download, FileText } from 'lucide-react';
import {
  listAttachments,
  getDownloadUrl,
  documentLabel,
  isGenerated,
  type DocumentEntry,
} from '../api/documentsApi';

interface Props {
  processInstanceId: string;
  /** Change it to read the list again. */
  refreshKey?: number | string;
}

/** A case's documents: those the applicant uploaded and those the system made. */
export default function DocumentsCard({ processInstanceId, refreshKey }: Props) {
  const { t } = useTranslation('components');
  const [loaded, setLoaded] = useState<{ id: string; docs: DocumentEntry[] } | null>(null);
  const docs = loaded?.id === processInstanceId ? loaded.docs : null;
  const shownFor = useRef<string | null>(null);
  const [failure, setFailure] = useState<Failure | null>(null);

  useEffect(() => {
    let cancelled = false;
    // A failed second read leaves the list as it is.
    const again = shownFor.current === processInstanceId;
    if (!again) setFailure(null);
    listAttachments(processInstanceId)
      .then((d) => {
        if (cancelled) return;
        shownFor.current = processInstanceId;
        setLoaded({ id: processInstanceId, docs: d });
        setFailure(null);
      })
      .catch((e) => {
        if (cancelled || again) return;
        setFailure({ action: 'loadDocuments', cause: e });
        setLoaded({ id: processInstanceId, docs: [] });
      });
    return () => {
      cancelled = true;
    };
  }, [processInstanceId, refreshKey]);

  async function handleDownload(attachmentId: string) {
    try {
      const d = await getDownloadUrl(attachmentId);
      window.open(d.url, '_blank', 'noopener,noreferrer');
    } catch (e) {
      setFailure({ action: 'downloadFile', cause: e });
    }
  }

  const generated = (docs ?? []).filter((d) => isGenerated(d.category));
  const submitted = (docs ?? []).filter((d) => !isGenerated(d.category));
  const error = failureText(t, failure);

  return (
    <div className="card documents-card">
      <div className="card-head">
        <h2 className="card-title">{t('documents.title')}</h2>
      </div>
      {error && <p className="form-error">{error}</p>}
      {docs === null && !error && <p className="form-intro">{t('common:feedback.loading')}</p>}
      {docs !== null && (
        <>
          <Section
            title={t('documents.submittedByApplicant')}
            docs={submitted}
            onDownload={handleDownload}
          />
          <Section
            title={t('documents.generatedBySystem')}
            docs={generated}
            onDownload={handleDownload}
          />
        </>
      )}
    </div>
  );
}

function Section({
  title,
  docs,
  onDownload,
}: {
  title: string;
  docs: DocumentEntry[];
  onDownload: (id: string) => void;
}) {
  const { t } = useTranslation('components');
  return (
    <section className="documents-card-section">
      <h3 className="documents-card-section-title">{title}</h3>
      {docs.length === 0 ? (
        <p className="documents-card-empty">{t('documents.empty')}</p>
      ) : (
        <ul className="document-list">
          {docs.map((d) => (
            <li key={d.id} className="document-row">
              <span className="document-row-icon" aria-hidden="true">
                <FileText size={18} />
              </span>
              <div className="document-row-meta">
                <span className="document-row-title">{documentLabel(t, d.category)}</span>
                <span className="document-row-sub">{d.filename}</span>
              </div>
              <button
                type="button"
                className="icon-btn"
                onClick={() => onDownload(d.id)}
                aria-label={`${t('common:actions.download')}: ${d.filename}`}
                title={t('common:actions.download')}
              >
                <Download aria-hidden="true" />
              </button>
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}
