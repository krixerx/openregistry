package com.openregistry.engine.casehistory;

import java.time.Instant;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import org.cibseven.bpm.engine.ActivityTypes;
import org.cibseven.bpm.engine.history.HistoricProcessInstance;
import org.cibseven.bpm.engine.impl.cfg.TransactionState;
import org.cibseven.bpm.engine.impl.context.Context;
import org.cibseven.bpm.engine.impl.history.event.HistoricActivityInstanceEventEntity;
import org.cibseven.bpm.engine.impl.history.event.HistoricIdentityLinkLogEventEntity;
import org.cibseven.bpm.engine.impl.history.event.HistoricProcessInstanceEventEntity;
import org.cibseven.bpm.engine.impl.history.event.HistoricTaskInstanceEventEntity;
import org.cibseven.bpm.engine.impl.history.event.HistoricVariableUpdateEventEntity;
import org.cibseven.bpm.engine.impl.history.event.HistoryEvent;
import org.cibseven.bpm.engine.impl.history.event.HistoryEventTypes;
import org.cibseven.bpm.engine.impl.history.handler.HistoryEventHandler;
import org.cibseven.bpm.engine.impl.interceptor.CommandContext;
import org.cibseven.bpm.engine.impl.persistence.entity.TaskEntity;
import org.cibseven.bpm.engine.impl.util.ClockUtil;
import org.cibseven.bpm.engine.task.IdentityLinkType;
import org.cibseven.bpm.model.bpmn.BpmnModelInstance;
import org.cibseven.bpm.model.bpmn.instance.UserTask;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Maps the engine's history events to case events and writes them to the outbox in the engine's
 * transaction; the mapping and the per-command state it needs are in docs/cib7.md, "Case events".
 */
class CaseHistoryEventHandler implements HistoryEventHandler {

  static final String DECISION = "decision";
  static final String CASE_NAMED = "case-named";

  private final CaseEventOutbox outbox;
  private final CaseDataAllowlist allowlist;
  private final Runnable afterCommit;
  private final JsonMapper json = JsonMapper.builder().build();
  private final Map<String, UserTaskInfo> userTasks = new ConcurrentHashMap<>();
  private final Map<CommandContext, CommandState> commands =
      Collections.synchronizedMap(new WeakHashMap<>());

  CaseHistoryEventHandler(
      CaseEventOutbox outbox, CaseDataAllowlist allowlist, Runnable afterCommit) {
    this.outbox = outbox;
    this.allowlist = allowlist;
    this.afterCommit = afterCommit;
  }

  @Override
  public void handleEvents(List<HistoryEvent> events) {
    events.forEach(this::handleEvent);
  }

  @Override
  public void handleEvent(HistoryEvent event) {
    String caseId =
        event.getRootProcessInstanceId() != null
            ? event.getRootProcessInstanceId()
            : event.getProcessInstanceId();
    if (caseId == null) {
      return;
    }
    switch (event) {
      case HistoricProcessInstanceEventEntity process -> onProcess(caseId, process);
      case HistoricTaskInstanceEventEntity task -> onTask(caseId, task);
      case HistoricActivityInstanceEventEntity activity -> onActivity(caseId, activity);
      case HistoricVariableUpdateEventEntity variable -> onVariable(caseId, variable);
      case HistoricIdentityLinkLogEventEntity link -> onIdentityLink(link);
      default -> {}
    }
  }

  private void onProcess(String caseId, HistoricProcessInstanceEventEntity event) {
    if (!caseId.equals(event.getProcessInstanceId())) {
      return;
    }
    if (event.isEventOfType(HistoryEventTypes.PROCESS_INSTANCE_START)) {
      ObjectNode facts = facts("case-started");
      facts.put("serviceKey", event.getProcessDefinitionKey());
      facts.put("processDefinitionId", event.getProcessDefinitionId());
      facts.put("startedBy", event.getStartUserId());
      facts.put("businessKey", event.getBusinessKey());
      outbox.start(caseId, time(event.getStartTime()), facts);
      written();
    } else if (event.isEventOfType(HistoryEventTypes.PROCESS_INSTANCE_END)) {
      boolean completed = HistoricProcessInstance.STATE_COMPLETED.equals(event.getState());
      ObjectNode facts = facts("case-ended");
      facts.put("status", completed ? "completed" : "cancelled");
      facts.put("endActivityId", completed ? event.getEndActivityId() : null);
      facts.put("reason", completed ? null : event.getDeleteReason());
      if (outbox.end(caseId, time(event.getEndTime()), facts)) {
        written();
      }
    }
  }

  /** Records the display name of the case's applicant; called once at the start of a case. */
  void named(String caseId, String applicantName) {
    ObjectNode facts = facts(CASE_NAMED);
    facts.put("name", applicantName);
    append(caseId, null, facts);
  }

  private void onTask(String caseId, HistoricTaskInstanceEventEntity event) {
    String taskId = event.getTaskId();
    if (event.isEventOfType(HistoryEventTypes.TASK_INSTANCE_CREATE)) {
      state().created.put(taskId, Objects.toString(event.getAssignee(), ""));
      UserTaskInfo info = userTask(event.getProcessDefinitionId(), event.getTaskDefinitionKey());
      ObjectNode facts = facts("step-opened");
      facts.put("stepId", taskId);
      facts.put("kind", "user");
      facts.put("taskKey", event.getTaskDefinitionKey());
      facts.put("name", event.getName());
      facts.put("formRef", info.formRef());
      facts.put("candidateGroup", info.candidateGroup());
      facts.put("assignee", event.getAssignee());
      append(caseId, event.getStartTime(), facts);
    } else if (event.isEventOfType(HistoryEventTypes.TASK_INSTANCE_UPDATE)) {
      CommandState state = state();
      if (!state.assigneeLinked.remove(taskId)) {
        return;
      }
      String assignee = Objects.toString(event.getAssignee(), "");
      if (assignee.equals(state.created.get(taskId))) {
        return;
      }
      state.created.computeIfPresent(taskId, (k, v) -> assignee);
      ObjectNode facts = facts("step-assigned");
      facts.put("stepId", taskId);
      facts.put("assignee", event.getAssignee());
      append(caseId, null, facts);
    } else if (event.isEventOfType(HistoryEventTypes.TASK_INSTANCE_COMPLETE)
        || event.isEventOfType(HistoryEventTypes.TASK_INSTANCE_DELETE)) {
      // A deletion reports the task as "complete" with the delete reason, so the reason decides.
      if (TaskEntity.DELETE_REASON_COMPLETED.equals(event.getDeleteReason())) {
        ObjectNode facts = facts("step-completed");
        facts.put("stepId", taskId);
        facts.put("assignee", event.getAssignee());
        facts.put("completedBy", Context.getCommandContext().getAuthenticatedUserId());
        facts.put("outcome", state().decisions.get(caseId));
        append(caseId, event.getEndTime(), facts);
      } else {
        ObjectNode facts = facts("step-cancelled");
        facts.put("stepId", taskId);
        append(caseId, event.getEndTime(), facts);
      }
    }
  }

  private void onActivity(String caseId, HistoricActivityInstanceEventEntity event) {
    if (!ActivityTypes.TASK_RECEIVE_TASK.equals(event.getActivityType())) {
      return;
    }
    if (event.isEventOfType(HistoryEventTypes.ACTIVITY_INSTANCE_START)) {
      ObjectNode facts = facts("step-opened");
      facts.put("stepId", event.getActivityInstanceId());
      facts.put("kind", "wait");
      facts.put("taskKey", event.getActivityId());
      facts.put("name", event.getActivityName());
      facts.putNull("formRef");
      facts.putNull("candidateGroup");
      facts.putNull("assignee");
      append(caseId, event.getStartTime(), facts);
    } else if (event.isEventOfType(HistoryEventTypes.ACTIVITY_INSTANCE_END)) {
      ObjectNode facts;
      if (event.isCanceled()) {
        facts = facts("step-cancelled");
        facts.put("stepId", event.getActivityInstanceId());
      } else {
        facts = facts("step-completed");
        facts.put("stepId", event.getActivityInstanceId());
        facts.putNull("assignee");
        facts.put("outcome", state().decisions.get(caseId));
      }
      append(caseId, event.getEndTime(), facts);
    }
  }

  private void onVariable(String caseId, HistoricVariableUpdateEventEntity event) {
    boolean change =
        event.isEventOfType(HistoryEventTypes.VARIABLE_INSTANCE_CREATE)
            || event.isEventOfType(HistoryEventTypes.VARIABLE_INSTANCE_UPDATE);
    boolean processScope =
        event.getTaskId() == null
            && event.getExecutionId() != null
            && event.getExecutionId().equals(event.getProcessInstanceId());
    if (!change
        || !processScope
        || !allowlist.allows(event.getProcessDefinitionKey(), event.getVariableName())) {
      return;
    }
    VariableValues.toJson(event, json)
        .ifPresent(
            value -> {
              if (DECISION.equals(event.getVariableName())) {
                state().decisions.put(caseId, value.isNull() ? null : scalar(value));
              }
              ObjectNode facts = facts("data-changed");
              facts.put("name", event.getVariableName());
              facts.set("value", value);
              append(caseId, event.getTimestamp(), facts);
            });
  }

  private void onIdentityLink(HistoricIdentityLinkLogEventEntity event) {
    if (IdentityLinkType.ASSIGNEE.equals(event.getType()) && event.getTaskId() != null) {
      state().assigneeLinked.add(event.getTaskId());
    }
  }

  private static String scalar(JsonNode value) {
    return value.isString() ? value.asString() : value.toString();
  }

  private ObjectNode facts(String type) {
    ObjectNode facts = json.createObjectNode();
    facts.put("type", type);
    return facts;
  }

  private void append(String caseId, Date occurredAt, ObjectNode facts) {
    if (outbox.append(caseId, time(occurredAt), facts)) {
      written();
    }
  }

  private static Instant time(Date date) {
    return (date != null ? date : ClockUtil.getCurrentTime()).toInstant();
  }

  /** Nudges the dispatcher once per command, after its transaction committed. */
  private void written() {
    CommandContext context = Context.getCommandContext();
    CommandState state = state();
    if (context != null && !state.nudgeRegistered) {
      state.nudgeRegistered = true;
      context
          .getTransactionContext()
          .addTransactionListener(TransactionState.COMMITTED, committed -> afterCommit.run());
    }
  }

  private UserTaskInfo userTask(String processDefinitionId, String taskKey) {
    return userTasks.computeIfAbsent(
        processDefinitionId + "#" + taskKey,
        k -> {
          BpmnModelInstance model =
              Context.getProcessEngineConfiguration()
                  .getDeploymentCache()
                  .findBpmnModelInstanceForProcessDefinition(processDefinitionId);
          if (model == null || !(model.getModelElementById(taskKey) instanceof UserTask task)) {
            return new UserTaskInfo(null, null);
          }
          return new UserTaskInfo(task.getCamundaFormRef(), firstGroup(task));
        });
  }

  /** The first static candidate group without a leading slash; an expression gives none. */
  private static String firstGroup(UserTask task) {
    List<String> groups = task.getCamundaCandidateGroupsList();
    if (groups == null || groups.isEmpty()) {
      return null;
    }
    String group = groups.getFirst().trim();
    if (group.isEmpty() || group.contains("${") || group.contains("#{")) {
      return null;
    }
    return group.startsWith("/") ? group.substring(1) : group;
  }

  private CommandState state() {
    CommandContext context = Context.getCommandContext();
    if (context == null) {
      return new CommandState();
    }
    // Weak keys: a command's state goes with its context. It is not removed on close, because
    // task update events fire from the engine's own close listeners.
    return commands.computeIfAbsent(context, c -> new CommandState());
  }

  private record UserTaskInfo(String formRef, String candidateGroup) {}

  /** What one engine command has seen so far. */
  private static final class CommandState {
    final Map<String, String> decisions = new HashMap<>();
    final Map<String, String> created = new HashMap<>();
    final Set<String> assigneeLinked = new HashSet<>();
    boolean nudgeRegistered;
  }
}
