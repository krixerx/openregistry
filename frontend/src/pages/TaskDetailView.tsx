import { useEffect, useState, useCallback } from 'react';
import { useTranslation } from 'react-i18next';
import {
  getDeployedForm,
  getServiceModel,
  getTask,
  type CamundaTask,
  type CamundaVariables,
} from '../api/tasksApi';
import { getTaskFormValues, submitTask } from '../api/formsApi';
import DeployedForm from '../form-renderer/DeployedForm';
import { translateBackendName } from '../i18n/backendNames';
import { failureText, type Failure } from '../i18n/errorText';
import DocumentsCard from '../components/DocumentsCard';
import ProcessTimeline from '../components/ProcessTimeline';

/** One task: its form, and completing it. Used by the task page and by the worklist. */
export interface TaskDetailViewProps {
  taskId: string;
  onCompleted: () => void;
  /** Above the form, for example a Back button. */
  topSlot?: React.ReactNode;
  /** The page around it shows the documents. */
  hideDocuments?: boolean;
  /** The page around it shows the title. */
  hideOwnHeader?: boolean;
  /** Gives the page around it the service name and the outcome. */
  onLoaded?: (info: TaskLoadedInfo) => void;
}

export interface TaskLoadedInfo {
  processInstanceId: string;
  processDefinitionKey: string;
  serviceName: string;
  outcome: string;
  isInFlight: boolean;
}

export default function TaskDetailView({
  taskId,
  onCompleted,
  topSlot,
  hideDocuments = false,
  hideOwnHeader = false,
  onLoaded,
}: TaskDetailViewProps) {
  const { t } = useTranslation('task-detail');
  const [task, setTask] = useState<CamundaTask | null>(null);
  const [data, setData] = useState<Record<string, unknown>>({});
  const [serviceName, setServiceName] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);
  const [submitting, setSubmitting] = useState(false);
  const [failure, setFailure] = useState<Failure | null>(null);

  const loadForm = useCallback(() => getDeployedForm(taskId), [taskId]);

  const load = useCallback(async () => {
    setLoading(true);
    setFailure(null);
    setTask(null);
    setData({});
    setServiceName(null);
    try {
      const [loaded, form] = await Promise.all([getTask(taskId), getTaskFormValues(taskId)]);
      setTask(loaded);
      setData(form.values);
      // Only for the title, so the form is not held up and a failure does no harm.
      try {
        const key = processDefinitionKeyFromId(loaded.processDefinitionId);
        setServiceName((await getServiceModel(key)).name);
      } catch {
        setServiceName(null);
      }
    } catch (e) {
      setFailure({ action: 'loadTask', cause: e });
    } finally {
      setLoading(false);
    }
  }, [taskId]);

  useEffect(() => {
    load();
  }, [load]);

  useEffect(() => {
    if (task && onLoaded) {
      onLoaded({
        processInstanceId: task.processInstanceId,
        processDefinitionKey: processDefinitionKeyFromId(task.processDefinitionId),
        serviceName: serviceName ?? task.name,
        outcome: task.name,
        isInFlight: true,
      });
    }
  }, [task, serviceName, onLoaded]);

  async function handleComplete(variables: CamundaVariables) {
    setSubmitting(true);
    setFailure(null);
    try {
      await submitTask(taskId, variables);
    } catch (e) {
      setFailure({ action: 'completeTask', cause: e });
      setSubmitting(false);
      return false;
    }
    onCompleted();
    return true;
  }

  const error = failureText(t, failure);

  if (loading) {
    return (
      <div className="card">
        {topSlot && !hideOwnHeader && <div className="card-head">{topSlot}</div>}
        <p className="muted">{t('feedback.loadingTask')}</p>
      </div>
    );
  }

  if (!task) {
    return (
      <div className="card">
        {topSlot && !hideOwnHeader && <div className="card-head">{topSlot}</div>}
        <p className="form-error">{error ?? t('errors.taskNotFound')}</p>
      </div>
    );
  }

  return (
    <>
      <ProcessTimeline processInstanceId={task.processInstanceId} />
      <div className="card">
        {!hideOwnHeader && (
          <div className="card-head">
            <h1 className="card-title">{translateBackendName(t, task.name)}</h1>
            {topSlot}
          </div>
        )}

        {error && <p className="form-error">{error}</p>}

        {task.camundaFormRef ? (
          <DeployedForm
            load={loadForm}
            formId={task.camundaFormRef.key}
            task={task}
            data={data}
            onComplete={handleComplete}
            submitting={submitting}
          />
        ) : (
          <p className="form-error">{t('common:schemaForm.missing')}</p>
        )}
      </div>
      {!hideDocuments && <DocumentsCard processInstanceId={task.processInstanceId} />}
    </>
  );
}

/** From `<key>:<version>:<id>`. */
function processDefinitionKeyFromId(processDefinitionId: string): string {
  return processDefinitionId.split(':')[0] ?? processDefinitionId;
}
