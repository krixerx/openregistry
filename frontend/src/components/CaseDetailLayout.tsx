import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { ArrowLeft } from 'lucide-react';
import { translateBackendName } from '../i18n/backendNames';
import DocumentsCard from './DocumentsCard';
import CaseHeaderRosette from './CaseHeaderRosette';
import { BACKOFFICE } from '../portal';
import { CategoryIcon } from '../services/CategoryIcon';
import type { CategoryId } from '../services/categories';

/**
 * The frame of a case page: a header in the colour of the service, the content, and the documents
 * beside it. The page itself reads the data.
 */
export interface CaseDetailLayoutProps {
  /** Sets the colour and the icon. */
  category: CategoryId | null;
  serviceName: string | null;
  title: string;
  /** The name of the end event, or who has the case now. */
  outcome: string | null;
  /** The status pulses while the case is open. */
  isInFlight: boolean;
  onBack: () => void;
  /** Null while loading; the documents column then stays empty. */
  processInstanceId: string | null;
  /** Change it to read the documents and the rosette again; the old ones stay meanwhile. */
  refreshKey?: number;
  children: ReactNode;
}

export default function CaseDetailLayout({
  category,
  serviceName,
  title,
  outcome,
  isInFlight,
  onBack,
  processInstanceId,
  refreshKey,
  children,
}: CaseDetailLayoutProps) {
  const { t } = useTranslation('components');
  return (
    <div className="case-detail">
      <header
        className={`case-detail-head${category ? ` cat-${category}` : ''}${BACKOFFICE ? '' : ' banner'}`}
      >
        <button
          type="button"
          className="case-detail-back"
          onClick={onBack}
          aria-label={t('common:actions.back')}
        >
          <ArrowLeft size={18} aria-hidden="true" />
          <span>{t('common:actions.back')}</span>
        </button>
        <div className="case-detail-bread">
          {category && serviceName && (
            <span className="case-detail-eyebrow">
              {BACKOFFICE && (
                <span className="case-detail-eyebrow-icon" aria-hidden="true">
                  <CategoryIcon id={category} size={14} />
                </span>
              )}
              {translateBackendName(t, serviceName)}
            </span>
          )}
          <h1 className="case-detail-title">{title}</h1>
        </div>
        {!BACKOFFICE && processInstanceId && category && (
          <CaseHeaderRosette
            processInstanceId={processInstanceId}
            category={category}
            refreshKey={refreshKey}
          />
        )}
        {outcome && (
          <span className={`case-detail-status${isInFlight ? ' in-flight' : ' ended'}`}>
            {translateBackendName(t, outcome)}
          </span>
        )}
      </header>

      <div className="case-detail-grid">
        <div className="case-detail-main">{children}</div>
        <aside className="case-detail-sidebar">
          {processInstanceId && (
            <DocumentsCard processInstanceId={processInstanceId} refreshKey={refreshKey} />
          )}
        </aside>
      </div>
    </div>
  );
}
