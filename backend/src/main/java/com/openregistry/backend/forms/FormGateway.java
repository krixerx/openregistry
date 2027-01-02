package com.openregistry.backend.forms;

import com.openregistry.backend.casehistory.CaseHistory;
import com.openregistry.backend.casehistory.CaseHistoryReader;
import com.openregistry.backend.casehistory.CaseHistoryStep;
import com.openregistry.backend.casehistory.CaseHistoryStepRepository;
import com.openregistry.backend.forms.CallerEngine.EngineException;
import com.openregistry.backend.forms.FormDescriptors.Descriptor;
import com.openregistry.backend.forms.FormDescriptors.Form;
import com.openregistry.backend.forms.FormValues.BadValues;
import com.openregistry.backend.security.CaseAccessService;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Reads, drafts, submits and starts the forms of any service by their descriptors: record fields go
 * to the case record, the rest to the engine.
 */
@Service
public class FormGateway {

  private static final Logger log = LoggerFactory.getLogger(FormGateway.class);

  private static final Pattern ID = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9:._-]{0,63}$");
  private static final Pattern PROCESS_KEY = Pattern.compile("^[A-Za-z][A-Za-z0-9_-]{0,63}$");
  private static final Pattern FORM_ID = Pattern.compile("^[a-z][a-z0-9-]{0,62}$");

  /** A null body is an empty answer. */
  public record Answer(int status, Object body) {
    static Answer ok(Object body) {
      return new Answer(200, body);
    }

    static Answer error(int status, String code, String message) {
      return new Answer(status, Map.of("code", code, "message", message));
    }
  }

  private record TaskInfo(
      String taskId,
      String caseId,
      String formId,
      String processKey,
      String definitionId,
      String assignee) {}

  private final CallerEngine callerEngine;
  private final RegistryClient registryClient;
  private final FormDescriptors formDescriptors;
  private final FormSchemas formSchemas;
  private final CaseAccessService caseAccessService;
  private final CaseHistoryReader caseHistoryReader;
  private final CaseHistoryStepRepository caseHistoryStepRepository;
  private final ObjectMapper objectMapper = new ObjectMapper();

  public FormGateway(
      CallerEngine callerEngine,
      RegistryClient registryClient,
      FormDescriptors formDescriptors,
      FormSchemas formSchemas,
      CaseAccessService caseAccessService,
      CaseHistoryReader caseHistoryReader,
      CaseHistoryStepRepository caseHistoryStepRepository) {
    this.callerEngine = callerEngine;
    this.registryClient = registryClient;
    this.formDescriptors = formDescriptors;
    this.formSchemas = formSchemas;
    this.caseAccessService = caseAccessService;
    this.caseHistoryReader = caseHistoryReader;
    this.caseHistoryStepRepository = caseHistoryStepRepository;
  }

  public Answer taskValues(String taskId) {
    String me = caseAccessService.callerUsername();
    Optional<TaskInfo> found = visibleTask(taskId);
    if (found.isEmpty() || !caseAccessService.canAccessCase(found.get().caseId())) {
      log.warn("Refused the form values of task {} to {}: no access or no such task", taskId, me);
      return notFound();
    }
    TaskInfo task = found.get();
    ObjectNode values = FormValues.readable(callerEngine.formVariables(bearer(), task.taskId()));
    boolean draft = false;
    Optional<Descriptor> descriptor = formDescriptors.forProcess(task.processKey());
    Optional<Form> form = descriptor.flatMap(d -> d.form(task.formId()));
    if (form.isPresent() && descriptor.get().record() != null) {
      Optional<ObjectNode> row;
      try {
        row = registryClient.get(descriptor.get().record(), task.caseId());
      } catch (RegistryException e) {
        return registryFailure(e);
      }
      if (row.isPresent()) {
        JsonNode drafted = row.get().path("draft");
        draft = drafted.isObject();
        for (String field : form.get().reads()) {
          if (form.get().engine().contains(field)) {
            continue;
          }
          JsonNode value =
              draft && form.get().record().contains(field) && drafted.has(field)
                  ? drafted.get(field)
                  : row.get().get(field);
          if (value != null && !value.isNull()) {
            values.set(field, value);
          }
        }
      }
    }
    ObjectNode answer = objectMapper.createObjectNode();
    answer.set("values", values);
    answer.put("draft", draft);
    return Answer.ok(answer);
  }

  /** Record fields go to the draft; the engine gets nothing. */
  public Answer saveDraft(String taskId, JsonNode body) {
    JsonNode variables = body == null ? null : body.get("variables");
    Optional<TaskInfo> found = writableTask(taskId);
    if (found.isEmpty()) {
      return notFound();
    }
    TaskInfo task = found.get();
    if (reviewsOwnCase(task)) {
      return ownCase(task);
    }
    Optional<Descriptor> descriptor = formDescriptors.forProcess(task.processKey());
    Optional<Form> form = descriptor.flatMap(d -> d.form(task.formId()));
    try {
      Uploads.requireOwn(FormValues.values(variables), caseAccessService.callerUsername());
      if (form.isEmpty() || !form.get().recordBacked()) {
        if (variables != null && variables.isObject() && !variables.isEmpty()) {
          callerEngine.saveLocal(bearer(), task.taskId(), (ObjectNode) variables);
        }
        return new Answer(204, null);
      }
      ObjectNode values = FormValues.values(variables);
      Optional<Answer> refused = refuseUnknown(task, form.get(), values);
      if (refused.isPresent()) {
        return refused.get();
      }
      List<String> violations =
          formSchemas.violations(task.processKey(), task.formId(), values.toString(), true);
      if (!violations.isEmpty()) {
        return invalid(task, violations);
      }
      registryClient.saveDraft(
          descriptor.get().record(), task.caseId(), FormValues.subset(values, form.get().record()));
      ObjectNode engineFields = FormValues.typedSubset(variables, form.get().engine());
      if (!engineFields.isEmpty()) {
        callerEngine.saveLocal(bearer(), task.taskId(), engineFields);
      }
      return new Answer(204, null);
    } catch (BadValues e) {
      return Answer.error(400, "invalid_values", e.getMessage());
    } catch (RegistryException e) {
      return registryFailure(e);
    } catch (EngineException e) {
      return engineFailure(e);
    }
  }

  /**
   * Writes the record first, so a failed completion can be repeated. If only the answer was lost,
   * the case history shows the task done.
   */
  public Answer submit(String taskId, JsonNode body) {
    JsonNode variables = body == null ? null : body.get("variables");
    String me = caseAccessService.callerUsername();
    if (!validId(taskId)) {
      return notFound();
    }
    Optional<JsonNode> visible = callerEngine.task(bearer(), taskId);
    if (visible.isEmpty()) {
      return alreadySubmitted(taskId, me);
    }
    Optional<TaskInfo> found = writable(visible.get(), me);
    if (found.isEmpty()) {
      log.warn("Refused to submit task {} for {}: not its assignee or candidate", taskId, me);
      return notFound();
    }
    TaskInfo task = found.get();
    if (reviewsOwnCase(task)) {
      return ownCase(task);
    }
    Optional<Descriptor> descriptor = formDescriptors.forProcess(task.processKey());
    Optional<Form> form = descriptor.flatMap(d -> d.form(task.formId()));
    ObjectNode engineFields;
    try {
      Uploads.requireOwn(FormValues.values(variables), me);
      if (form.isEmpty()) {
        engineFields =
            variables != null && variables.isObject()
                ? (ObjectNode) variables
                : objectMapper.createObjectNode();
      } else {
        ObjectNode values = FormValues.values(variables);
        Optional<Answer> refused = refuseUnknown(task, form.get(), values);
        if (refused.isPresent()) {
          return refused.get();
        }
        List<String> violations =
            formSchemas.violations(task.processKey(), task.formId(), values.toString(), false);
        if (!violations.isEmpty()) {
          return invalid(task, violations);
        }
        if (form.get().recordBacked()) {
          Optional<Answer> written = writeRecord(task, descriptor.get(), form.get(), values, me);
          if (written.isPresent()) {
            return written.get();
          }
        }
        engineFields = FormValues.typedSubset(variables, form.get().engine());
      }
    } catch (BadValues e) {
      return Answer.error(400, "invalid_values", e.getMessage());
    } catch (RegistryException e) {
      return registryFailure(e);
    }
    if (task.assignee() == null) {
      claimBeforeCompleting(task.taskId(), me);
    }
    try {
      callerEngine.complete(bearer(), task.taskId(), engineFields);
    } catch (EngineException e) {
      if (callerEngine.task(bearer(), taskId).isEmpty()) {
        return alreadySubmitted(taskId, me);
      }
      log.warn("The engine refused to complete task {}: {} {}", taskId, e.status(), e.getMessage());
      return switch (e.status()) {
        case 400 -> Answer.error(400, "engine_rejected", e.getMessage());
        case 403 -> refused(e);
        default -> Answer.error(502, "engine_failed", "The engine could not complete the task.");
      };
    }
    return new Answer(204, null);
  }

  /**
   * Nobody reviews their own application. The group cannot tell, because an assisted case offers
   * the applicant's tasks to civil servants too.
   */
  private boolean reviewsOwnCase(TaskInfo task) {
    return !Objects.equals(caseAccessService.callerUsername(), task.assignee())
        && caseAccessService.isCaseStarter(task.caseId());
  }

  private Answer ownCase(TaskInfo task) {
    log.warn(
        "Refused task {} of case {} to {}: they applied for the case themselves",
        task.taskId(),
        task.caseId(),
        caseAccessService.callerUsername());
    return Answer.error(
        403, "own_case", "A case cannot be reviewed by the person who applied for it.");
  }

  /** So the case history names who acted. A failed claim stops nothing: the completion decides. */
  private void claimBeforeCompleting(String taskId, String me) {
    try {
      callerEngine.claim(bearer(), taskId, me);
    } catch (EngineException e) {
      log.warn("Could not claim task {} for {} before completing: {}", taskId, me, e.status());
    }
  }

  public Answer start(String processKey, JsonNode body, String acceptLanguage) {
    if (processKey == null || !PROCESS_KEY.matcher(processKey).matches()) {
      return notFound();
    }
    JsonNode variables = body == null ? null : body.get("variables");
    ObjectNode typed =
        variables != null && variables.isObject()
            ? (ObjectNode) variables
            : objectMapper.createObjectNode();
    try {
      ObjectNode values = FormValues.values(typed);
      Uploads.requireOwn(values, caseAccessService.callerUsername());
      Optional<Descriptor> descriptor = formDescriptors.forProcess(processKey);
      if (descriptor.isPresent()) {
        for (String name : names(values)) {
          if (!descriptor.get().startEngine().contains(name)) {
            log.warn("Refused start field {} of {}: not a start field", name, processKey);
            return Answer.error(
                403, "not_writable", "Field '" + name + "' cannot be set when starting.");
          }
        }
      }
      List<String> violations =
          formSchemas.violations(processKey, FormSchemas.START, values.toString(), false);
      if (!violations.isEmpty()) {
        return Answer.error(
            400,
            "invalid_values",
            "invalid value when starting '" + processKey + "': " + String.join("; ", violations));
      }
      JsonNode started = callerEngine.start(bearer(), processKey, typed, acceptLanguage);
      ObjectNode answer = objectMapper.createObjectNode();
      answer.put("id", started.path("id").asString(null));
      return Answer.ok(answer);
    } catch (BadValues e) {
      return Answer.error(400, "invalid_values", e.getMessage());
    } catch (EngineException e) {
      return engineFailure(e);
    }
  }

  /** The history data and the record fields the form reads. */
  public Answer caseValues(String caseId, String formId) {
    if (!validId(caseId) || !caseAccessService.canAccessCase(caseId)) {
      log.warn(
          "Refused the values of case {} to {}: no access or no such case",
          caseId,
          caseAccessService.callerUsername());
      return notFound();
    }
    Optional<CaseHistory> record = caseHistoryReader.find(caseId);
    ObjectNode values =
        record.map(caseHistoryReader::data).orElseGet(objectMapper::createObjectNode).deepCopy();
    if (formId != null && FORM_ID.matcher(formId).matches() && record.isPresent()) {
      Optional<Descriptor> descriptor = formDescriptors.forProcess(record.get().getServiceKey());
      Optional<Form> form = descriptor.flatMap(d -> d.form(formId));
      if (form.isPresent() && descriptor.get().record() != null) {
        try {
          registryClient
              .get(descriptor.get().record(), caseId)
              .ifPresent(
                  row -> {
                    for (String field : form.get().reads()) {
                      JsonNode value = row.get(field);
                      if (!form.get().engine().contains(field)
                          && value != null
                          && !value.isNull()) {
                        values.set(field, value);
                      }
                    }
                  });
        } catch (RegistryException e) {
          return registryFailure(e);
        }
      }
    }
    ObjectNode answer = objectMapper.createObjectNode();
    answer.set("values", values);
    return Answer.ok(answer);
  }

  private Optional<Answer> writeRecord(
      TaskInfo task, Descriptor descriptor, Form form, ObjectNode values, String me) {
    String entity = descriptor.record();
    if (!form.identity().isEmpty()) {
      ObjectNode row =
          registryClient.get(entity, task.caseId()).orElseGet(objectMapper::createObjectNode);
      for (String field : form.identity()) {
        if (values.has(field) && !sameText(values.get(field), row.get(field))) {
          log.warn(
              "Refused to submit task {} for {}: identity field {} differs",
              task.taskId(),
              me,
              field);
          return Optional.of(
              Answer.error(
                  400, "identity_mismatch", "Field '" + field + "' does not match the account."));
        }
      }
    }
    ObjectNode meta = objectMapper.createObjectNode();
    meta.put("processDefinitionKey", task.processKey());
    meta.put("processDefinitionVersion", definitionVersion(task));
    meta.put("formId", task.formId());
    meta.put("submittedBy", me);
    registryClient.submit(
        entity, task.caseId(), task.taskId(), meta, FormValues.subset(values, form.record()));
    return Optional.empty();
  }

  private Answer alreadySubmitted(String taskId, String me) {
    Optional<CaseHistoryStep> step = caseHistoryStepRepository.findByStepId(taskId);
    if (step.isEmpty()) {
      return Answer.error(
          409, "submission_pending", "The task is not open; reload the case to see where it is.");
    }
    CaseHistoryStep s = step.get();
    boolean mine = me != null && (me.equals(s.getAssignee()) || me.equals(s.getCompletedBy()));
    if (!CaseHistoryStep.COMPLETED.equals(s.getStatus())
        || !mine
        || !caseAccessService.canAccessCase(s.getProcessInstanceId())) {
      log.warn("Refused task {} to {}: not open and not completed by them", taskId, me);
      return notFound();
    }
    Optional<Descriptor> descriptor =
        caseHistoryReader
            .find(s.getProcessInstanceId())
            .flatMap(r -> formDescriptors.forProcess(r.getServiceKey()));
    Optional<Form> form = descriptor.flatMap(d -> d.form(s.getFormRef()));
    if (form.isPresent() && form.get().recordBacked()) {
      try {
        String operation =
            registryClient
                .get(descriptor.get().record(), s.getProcessInstanceId())
                .map(row -> row.path("operationId").asString(null))
                .orElse(null);
        if (!taskId.equals(operation)) {
          log.warn("Task {} was completed, but the record holds another submit", taskId);
          return notFound();
        }
      } catch (RegistryException e) {
        return registryFailure(e);
      }
    }
    return Answer.ok(Map.of("status", "already_submitted"));
  }

  private Optional<Answer> refuseUnknown(TaskInfo task, Form form, ObjectNode values) {
    Set<String> known = new LinkedHashSet<>(form.record());
    known.addAll(form.identity());
    known.addAll(form.engine());
    for (String name : names(values)) {
      if (!known.contains(name)) {
        log.warn("Refused field {} on form {} of task {}", name, task.formId(), task.taskId());
        return Optional.of(
            Answer.error(403, "not_writable", "Field '" + name + "' is not on this form."));
      }
    }
    return Optional.empty();
  }

  private Optional<TaskInfo> visibleTask(String taskId) {
    if (!validId(taskId)) {
      return Optional.empty();
    }
    return callerEngine.task(bearer(), taskId).map(this::info);
  }

  /**
   * The assignee or a candidate, as in the engine. Seeing a task is not enough: civil servants may
   * read every one.
   */
  private Optional<TaskInfo> writableTask(String taskId) {
    String me = caseAccessService.callerUsername();
    if (!validId(taskId)) {
      return Optional.empty();
    }
    Optional<TaskInfo> task = callerEngine.task(bearer(), taskId).flatMap(t -> writable(t, me));
    if (task.isEmpty()) {
      log.warn("Refused to write task {} for {}: not its assignee or candidate", taskId, me);
    }
    return task;
  }

  private Optional<TaskInfo> writable(JsonNode task, String me) {
    TaskInfo info = info(task);
    if (me == null) {
      return Optional.empty();
    }
    if (me.equals(info.assignee())) {
      return Optional.of(info);
    }
    return callerEngine.isCandidate(bearer(), info.taskId(), me)
        ? Optional.of(info)
        : Optional.empty();
  }

  private TaskInfo info(JsonNode task) {
    String definitionId = task.path("processDefinitionId").asString(null);
    String formId = task.path("camundaFormRef").path("key").asString(null);
    if (formId == null || !FORM_ID.matcher(formId).matches()) {
      formId = task.path("formKey").asString(null);
    }
    return new TaskInfo(
        task.path("id").asString(null),
        task.path("processInstanceId").asString(null),
        formId,
        definitionKey(definitionId),
        definitionId,
        task.path("assignee").asString(null));
  }

  /** The engine leaves the key out of the id when it is too long. */
  private String definitionKey(String definitionId) {
    if (definitionId != null) {
      String[] parts = definitionId.split(":");
      if (parts.length == 3) {
        return parts[0];
      }
      return callerEngine.processDefinition(bearer(), definitionId).path("key").asString(null);
    }
    return null;
  }

  private int definitionVersion(TaskInfo task) {
    String[] parts = task.definitionId().split(":");
    if (parts.length == 3 && parts[1].matches("[0-9]{1,9}")) {
      return Integer.parseInt(parts[1]);
    }
    return callerEngine.processDefinition(bearer(), task.definitionId()).path("version").asInt(0);
  }

  private Answer invalid(TaskInfo task, List<String> violations) {
    log.warn("Refused the values of form {}: {}", task.formId(), violations);
    return Answer.error(
        400,
        "invalid_values",
        "invalid value for form '" + task.formId() + "': " + String.join("; ", violations));
  }

  private static Answer registryFailure(RegistryException e) {
    return switch (e.kind()) {
      case INVALID -> Answer.error(400, "invalid_values", e.getMessage());
      case CONSUMED ->
          Answer.error(409, "submission_closed", "This form was already submitted and processed.");
      case SUBMITTED, NOT_FOUND, WITHDRAWN ->
          Answer.error(409, "registry_conflict", "The case record is not in the expected state.");
      case UNAVAILABLE ->
          Answer.error(
              503, "registry_unavailable", "The case record could not be saved; try again.");
    };
  }

  static Answer engineFailure(EngineException e) {
    return switch (e.status()) {
      case 400 -> Answer.error(400, "engine_rejected", e.getMessage());
      case 403 -> refused(e);
      case 404 -> notFound();
      default -> Answer.error(502, "engine_failed", "The engine could not be reached.");
    };
  }

  /** Also 403, like the check of the gateway itself. */
  private static Answer refused(EngineException e) {
    return "VariablePolicyViolation".equals(e.type())
        ? Answer.error(403, "not_writable", e.getMessage())
        : Answer.error(403, "forbidden", e.getMessage());
  }

  private static Answer notFound() {
    return Answer.error(404, "not_found", "No such task or case.");
  }

  private static boolean validId(String id) {
    return id != null && ID.matcher(id).matches();
  }

  private static boolean sameText(JsonNode sent, JsonNode stored) {
    String a = sent == null || sent.isNull() ? "" : sent.asString("");
    String b = stored == null || stored.isNull() ? "" : stored.asString("");
    return Objects.equals(a.trim(), b.trim());
  }

  private static List<String> names(ObjectNode values) {
    List<String> names = new ArrayList<>();
    values.propertyNames().forEach(names::add);
    return names;
  }

  private static String bearer() {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    if (auth instanceof JwtAuthenticationToken jwt) {
      return jwt.getToken().getTokenValue();
    }
    throw new IllegalStateException("/api/forms is served only to a JWT caller");
  }
}
