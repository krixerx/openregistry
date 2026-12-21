package com.openregistry.backend.tasks;

import com.openregistry.backend.errors.ApiError;
import com.openregistry.backend.forms.CallerEngine;
import com.openregistry.backend.forms.CallerEngine.EngineException;
import com.openregistry.backend.security.CaseAccessService;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

/**
 * The caller's open tasks and a task's form (JWT class), read from the engine with the caller's own
 * Bearer, so the engine's grants decide what is listed.
 */
@RestController
@RequestMapping("/api/tasks")
public class TasksController {

  private static final Logger log = LoggerFactory.getLogger(TasksController.class);

  private static final Pattern ID = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9:._-]{0,63}$");

  private final CallerEngine engine;
  private final CaseAccessService caseAccess;

  public TasksController(CallerEngine engine, CaseAccessService caseAccess) {
    this.engine = engine;
    this.caseAccess = caseAccess;
  }

  /** An open user task the caller may see. */
  public record Task(
      String id,
      String name,
      String created,
      String processInstanceId,
      String processDefinitionId,
      String taskDefinitionKey,
      FormRef camundaFormRef,
      String assignee) {

    static Task of(JsonNode task) {
      JsonNode ref = task.path("camundaFormRef");
      return new Task(
          text(task, "id"),
          text(task, "name"),
          text(task, "created"),
          text(task, "processInstanceId"),
          text(task, "processDefinitionId"),
          text(task, "taskDefinitionKey"),
          ref.isObject()
              ? new FormRef(
                  text(ref, "key"),
                  text(ref, "binding"),
                  ref.path("version").isNumber() ? ref.path("version").asInt() : null)
              : null,
          text(task, "assignee"));
    }
  }

  /** The deployed form a task names: its form id, binding and pinned version. */
  public record FormRef(String key, String binding, Integer version) {}

  @GetMapping
  public List<Task> tasks(@RequestParam(required = false) String processInstanceId) {
    if (processInstanceId != null && !ID.matcher(processInstanceId).matches()) {
      return List.of();
    }
    List<Task> tasks = new ArrayList<>();
    for (JsonNode task : engine.tasks(bearer(), processInstanceId)) {
      tasks.add(Task.of(task));
    }
    return tasks;
  }

  @GetMapping("/{taskId}")
  public Task task(@PathVariable String taskId) {
    return engine
        .task(bearer(), checked(taskId))
        .map(Task::of)
        .orElseThrow(
            () -> {
              log.warn(
                  "Refused task {} to {}: no such task or not visible",
                  taskId,
                  caseAccess.callerUsername());
              return none();
            });
  }

  /** The Camunda form deployed with the task's process; the engine checks the task grant. */
  @GetMapping("/{taskId}/form")
  public JsonNode form(@PathVariable String taskId) {
    return engine.deployedForm(bearer(), checked(taskId));
  }

  @ExceptionHandler(EngineException.class)
  public ResponseEntity<ApiError> engineFailed(EngineException e) {
    HttpStatus status =
        e.status() == 403 || e.status() == 404 ? HttpStatus.NOT_FOUND : HttpStatus.BAD_GATEWAY;
    if (status == HttpStatus.BAD_GATEWAY) {
      log.warn("Engine call for a task read failed with {}", e.status());
    } else {
      log.warn(
          "Refused a task read to {}: the engine answered {}",
          caseAccess.callerUsername(),
          e.status());
    }
    return ResponseEntity.status(status)
        .body(
            status == HttpStatus.NOT_FOUND
                ? ApiError.forStatus(status)
                : new ApiError("engine_failed", "The engine could not be reached."));
  }

  private static String checked(String taskId) {
    if (!ID.matcher(taskId).matches()) {
      throw none();
    }
    return taskId;
  }

  private static ResponseStatusException none() {
    return new ResponseStatusException(HttpStatus.NOT_FOUND);
  }

  private static String text(JsonNode node, String field) {
    return node.path(field).isString() ? node.path(field).asString() : null;
  }

  private static String bearer() {
    if (SecurityContextHolder.getContext().getAuthentication()
        instanceof JwtAuthenticationToken j) {
      return j.getToken().getTokenValue();
    }
    throw new IllegalStateException("/api/tasks is served only to a JWT caller");
  }
}
