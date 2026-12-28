import { useCallback, useState } from 'react';
import { useNavigate, useParams } from 'react-router';
import { useTranslation } from 'react-i18next';
import ProcessHistoryView from './ProcessHistoryView';
import CaseDetailLayout from '../components/CaseDetailLayout';
import { categoryOf } from '../services/categories';
import { BACKOFFICE } from '../portal';
import CaseNews from '../notifications/CaseNews';
import { useCaseChanges } from '../notifications/NotificationsProvider';

/**
 * The page of one case, `/processes/:processInstanceId`: {@link ProcessHistoryView} in the case
 * frame.
 */
export default function CompletedProcessPage() {
  const { t } = useTranslation('process-detail');
  const { processInstanceId } = useParams<{ processInstanceId: string }>();
  const navigate = useNavigate();
  const backPath = BACKOFFICE ? '/' : '/my-processes';

  const [info, setInfo] = useState<{
    serviceName: string;
    outcome: string;
    isInFlight: boolean;
    processDefinitionKey: string;
  } | null>(null);

  const onLoaded = useCallback(
    (i: {
      serviceName: string;
      outcome: string;
      isInFlight: boolean;
      processDefinitionKey: string;
    }) => setInfo(i),
    [],
  );

  // Goes up when the case changes, and its parts then read it again.
  const [version, setVersion] = useState(0);
  useCaseChanges((ids) => {
    if (processInstanceId && (!ids || ids.has(processInstanceId))) setVersion((v) => v + 1);
  });

  if (!processInstanceId) {
    return (
      <div className="card">
        <p className="form-error">{t('errors.noProcessId')}</p>
      </div>
    );
  }

  return (
    <CaseDetailLayout
      category={info ? categoryOf(info.processDefinitionKey) : null}
      serviceName={info?.serviceName ?? null}
      title={t('header.title')}
      outcome={info?.outcome ?? null}
      isInFlight={info?.isInFlight ?? false}
      onBack={() => navigate(backPath)}
      processInstanceId={processInstanceId}
      refreshKey={version}
    >
      <CaseNews key={processInstanceId} processInstanceId={processInstanceId} />
      <ProcessHistoryView
        processInstanceId={processInstanceId}
        refreshKey={version}
        hideDocuments
        hideOwnHeader
        onLoaded={onLoaded}
      />
    </CaseDetailLayout>
  );
}
