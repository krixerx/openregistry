import { useCallback, useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { getServiceModel, type CamundaTask } from '../api/tasksApi';
import { getCaseHistory, type CaseHistory, type CaseStep } from '../api/caseHistoryApi';
import { activityNames as namesOf } from '../api/bpmn';
import { getCaseFormValues } from '../api/formsApi';
import { getLastForm } from '../api/caseFormApi';
import DeployedForm from '../form-renderer/DeployedForm';
import CertificateCard from '../components/CertificateCard';
import DocumentsCard from '../components/DocumentsCard';
import ProcessTimeline from '../components/ProcessTimeline';
import { translateBackendName } from '../i18n/backendNames';
import { formatDateTime } from '../i18n/format';
import { failureText, type Failure } from '../i18n/errorText';
import { useAuth } from '../auth/AuthProvider';
import { BACKOFFICE } from '../portal';
import { useNewest } from '../notifications/useNewest';

/**
 * A case, read-only: its progress and the form of the last completed step. Used by the case page
 * and by the worklist for a case without an open task.
 */
export interface ProcessHistoryViewProps {
  processInstanceId: string;
  /** At the right of the header, for example a Close button. */
  topSlot?: React.ReactNode;
  /** The page around it shows the documents. */
  hideDocuments?: boolean;
  /** The page around it shows the title. */
  hideOwnHeader?: boolean;
  /** Gives the page around it the service name and the outcome. */
  onLoaded?: (info: {
    serviceName: string;
    outcome: string;
    isInFlight: boolean;
    processDefinitionKey: string;
  }) => void;
  /** Change it to read the case again; the old one stays meanwhile. */
  refreshKey?: number;
}

interface LoadedState {
  pi: CaseHistory;
  /** Its form is the one shown. */
  lastTask: CaseStep;
  data: Record<string, unknown>;
  /** The name of the end event, or who has the case now. */
  outcome: string;
  serviceName: string;
}

/** A form needs a task, but the engine has none for a finished step. */
function synthesizeTask(step: CaseStep, pi: CaseHistory): CamundaTask {
  return {
    id: step.stepId,
    name: step.name,
    created: step.createdAt,
    processInstanceId: pi.processInstanceId,
    processDefinitionId: pi.processDefinitionId,
    taskDefinitionKey: step.taskKey,
    camundaFormRef: null,
    assignee: step.assignee,
  };
}

export default function ProcessHistoryView({
  processInstanceId,
  topSlot,
  hideDocuments = false,
  hideOwnHeader = false,
  onLoaded,
  refreshKey,
}: ProcessHistoryViewProps) {
  const { isCivilServant } = useAuth();
  const { t } = useTranslation('process-detail');
  const [state, setState] = useState<LoadedState | null>(null);
  const [loading, setLoading] = useState(true);
  const [failure, setFailure] = useState<Failure | null>(null);
  const error = failureText(t, failure);

  const loadForm = useCallback(() => getLastForm(processInstanceId), [processInstanceId]);

  const newest = useNewest();
  const shownFor = useRef<string | null>(null);

  const load = useCallback(async () => {
    const isNewest = newest();
    // A failed second read leaves what is shown.
    const again = shownFor.current === processInstanceId;
    if (!again) {
      shownFor.current = null;
      setLoading(true);
      setFailure(null);
      setState(null);
    }
    try {
      const pi = await getCaseHistory(processInstanceId);
      const model = await getServiceModel(pi.serviceKey);
      const completed = pi.steps.filter((st) => st.kind === 'user' && st.status === 'completed');
      if (completed.length === 0) {
        if (isNewest()) {
          setFailure({ key: 'errors.noCompletedTask' });
          setLoading(false);
        }
        return;
      }
      const lastTask = completed.reduce((a, b) => (b.position > a.position ? b : a));
      const activityNames = namesOf(model);
      const outcome =
        pi.status === 'cancelled'
          ? t('common:status.cancelled')
          : pi.status === 'completed'
            ? translateBackendName(t, activityNames.get(pi.outcome ?? '') ?? pi.outcome ?? '')
            : pi.openStep
              ? t('outcome.currentlyWith', { step: translateBackendName(t, pi.openStep.name) })
              : t('common:status.inProgress');
      const serviceName = translateBackendName(t, model.name ?? pi.serviceKey);
      const data = lastTask.formRef
        ? await getCaseFormValues(processInstanceId, lastTask.formRef)
        : {};
      if (!isNewest()) return;
      shownFor.current = processInstanceId;
      setState({ pi, lastTask, data, outcome, serviceName });
      setFailure(null);
      setLoading(false);
    } catch (e) {
      if (again || !isNewest()) return;
      setFailure({ action: 'loadProcess', cause: e });
      setLoading(false);
    }
  }, [processInstanceId, t, newest]);

  useEffect(() => {
    void load();
  }, [load, refreshKey]);

  useEffect(() => {
    if (state && onLoaded) {
      onLoaded({
        serviceName: state.serviceName,
        outcome: state.outcome,
        isInFlight: state.pi.status === 'running',
        processDefinitionKey: state.pi.serviceKey,
      });
    }
  }, [state, onLoaded]);

  if (loading) {
    return (
      <div className="card">
        {topSlot && <div className="card-head">{topSlot}</div>}
        <p className="muted">{t('feedback.loadingProcess')}</p>
      </div>
    );
  }

  if (!state) {
    return (
      <div className="card">
        {topSlot && <div className="card-head">{topSlot}</div>}
        <p className="form-error">{error ?? t('errors.processNotFound')}</p>
      </div>
    );
  }

  const isInFlight = state.pi.status === 'running';
  const stubTask = synthesizeTask(state.lastTask, state.pi);
  const stampDate = isInFlight
    ? (state.lastTask.endedAt ?? state.pi.startedAt)
    : (state.pi.endedAt ?? state.pi.startedAt);

  return (
    <>
      <ProcessTimeline processInstanceId={state.pi.processInstanceId} refreshKey={refreshKey} />
      {BACKOFFICE && isCivilServant && !isInFlight && (
        <CertificateCard
          key={state.pi.processInstanceId}
          processInstanceId={state.pi.processInstanceId}
        />
      )}
      <div className="card">
        {!hideOwnHeader && (
          <>
            <div className="card-head">
              <h1 className="card-title">{translateBackendName(t, state.lastTask.name)}</h1>
              {topSlot}
            </div>
            <p className="muted">
              {isInFlight ? t('stamp.submitted') : t('stamp.completed')} {formatDateTime(stampDate)}{' '}
              · <strong>{state.outcome}</strong>
            </p>
          </>
        )}

        <DeployedForm
          load={loadForm}
          reloadKey={`${state.lastTask.stepId}:${JSON.stringify(state.data)}`}
          task={stubTask}
          data={state.data}
          onComplete={() => Promise.resolve()}
          submitting={false}
          readOnly
        />
      </div>
      {!hideDocuments && (
        <DocumentsCard processInstanceId={state.pi.processInstanceId} refreshKey={refreshKey} />
      )}
    </>
  );
}
