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
 * Read-only view of a process instance. Loads the case's history from the
 * backend and renders the LAST completed user task's Camunda form with `readOnly` set, so
 * the viewer sees the same fields the case actually carried but can't edit
 * them. Works for both ended cases and in-flight cases (e.g. an applicant
 * watching a case that's parked with the back office).
 *
 * Used as the route body of CompletedProcessPage (deep-link `/processes/:id`)
 * AND inlined in the civil-servant worklist's right pane when a selected
 * case has no active user task and no incidents.
 */
export interface ProcessHistoryViewProps {
  processInstanceId: string;
  /** Optional element rendered on the right of the card head (e.g. a Close/Back button). */
  topSlot?: React.ReactNode;
  /** When true, parent is rendering the Documents card itself (e.g. in a sidebar). */
  hideDocuments?: boolean;
  /** When true, skip the form card's own header — parent owns the page title. */
  hideOwnHeader?: boolean;
  /** Fires once the historic data has loaded so the parent can surface service name / outcome. */
  onLoaded?: (info: {
    serviceName: string;
    outcome: string;
    isInFlight: boolean;
    processDefinitionKey: string;
  }) => void;
  /** Bump to read the case again, keeping what is shown meanwhile. */
  refreshKey?: number;
}

interface LoadedState {
  pi: CaseHistory;
  /** The last completed user step — its form drives the read-only render. */
  lastTask: CaseStep;
  /** The case data as the record holds it. */
  data: Record<string, unknown>;
  /** End-event label for ended cases, or "Currently with <step>" for in-flight. */
  outcome: string;
  /** Human-readable name of the process definition (service name). */
  serviceName: string;
}

/** Builds a CamundaTask shape from a completed step so the form contract holds. */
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
    // Reading the same case again is silent: what is shown stays, also on a failure.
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
      {/* Progress first: "where is my case and how did it get here" is the
          question this read-only view usually answers — the submitted form
          below is the supporting detail. */}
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
