package com.openregistry.backend.tasks;

import com.openregistry.backend.docs.ApiShapes;
import com.openregistry.backend.errors.ApiError;
import com.openregistry.backend.forms.CallerEngine;
import com.openregistry.backend.forms.CallerEngine.EngineException;
import com.openregistry.backend.security.CaseAccessService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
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
 * The caller's open tasks and their forms, read with the caller's own Bearer, so the engine's
 * grants decide.
 */
@RestController
@RequestMapping("/api/tasks")
@Tag(name = "Tasks and forms")
public class TasksController {

  private static final Logger log = LoggerFactory.getLogger(TasksController.class);

  private static final Pattern ID = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9:._-]{0,63}$");

  private final CallerEngine callerEngine;
  private final CaseAccessService caseAccessService;

  public TasksController(CallerEngine callerEngine, CaseAccessService caseAccessService) {
    this.callerEngine = callerEngine;
    this.caseAccessService = caseAccessService;
  }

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

  /** The form a task names, with its binding and version. */
  public record FormRef(String key, String binding, Integer version) {}

  @GetMapping
  @Operation(
      summary = "List the caller's open tasks",
      description =
          "The open user tasks the caller may see, optionally of one case. The owner of a case also"
              + " sees its review task; workable=true leaves such tasks out. An id that is not well"
              + " formed lists nothing.")
  @ApiResponse(
      responseCode = "502",
      description = "The engine could not be reached (engine_failed).")
  @ApiResponse(
      responseCode = "200",
      description = "The tasks.",
      content = @Content(array = @ArraySchema(schema = @Schema(implementation = Task.class))))
  public List<Task> tasks(
      @Parameter(description = "Only the tasks of this case (process instance id).")
          @RequestParam(required = false)
          String processInstanceId,
      @Parameter(
              description =
                  "Only the tasks assigned to the caller, and the unassigned ones they are a"
                      + " candidate for.")
          @RequestParam(defaultValue = "false")
          boolean workable) {
    if (processInstanceId != null && !ID.matcher(processInstanceId).matches()) {
      return List.of();
    }
    Iterable<JsonNode> found =
        workable
            ? callerEngine.workableTasks(bearer(), caseAccessService.callerUsername())
            : callerEngine.tasks(bearer(), processInstanceId);
    List<Task> tasks = new ArrayList<>();
    for (JsonNode node : found) {
      Task task = Task.of(node);
      if (processInstanceId == null || processInstanceId.equals(task.processInstanceId())) {
        tasks.add(task);
      }
    }
    return tasks;
  }

  @GetMapping("/{taskId}")
  @Operation(
      summary = "Read one task",
      description =
          "One open task the caller may see. Its camundaFormRef names the form to render.")
  @ApiResponse(responseCode = "404", description = "No such task, or not the caller's.")
  @ApiResponse(
      responseCode = "502",
      description = "The engine could not be reached (engine_failed).")
  @ApiResponse(
      responseCode = "200",
      description = "The task.",
      content = @Content(schema = @Schema(implementation = Task.class)))
  public Task task(@PathVariable String taskId) {
    return callerEngine
        .task(bearer(), checked(taskId))
        .map(Task::of)
        .orElseThrow(
            () -> {
              log.warn(
                  "Refused task {} to {}: no such task or not visible",
                  taskId,
                  caseAccessService.callerUsername());
              return none();
            });
  }

  /** The engine checks that the caller may see the task. */
  @GetMapping("/{taskId}/form")
  @Operation(
      summary = "Read a task's form",
      description =
          "The Camunda form JSON document deployed with the task's service, "
              + "with its texts in every language. It names the fields the task's "
              + "form accepts; their values are checked against the form's schema on "
              + "submit.")
  @ApiResponse(
      responseCode = "200",
      description = "The form document.",
      content = @Content(schema = @Schema(implementation = ApiShapes.CamundaForm.class)))
  @ApiResponse(responseCode = "404", description = "No such task, or not the caller's.")
  @ApiResponse(
      responseCode = "502",
      description = "The engine could not be reached (engine_failed).")
  public JsonNode form(@PathVariable String taskId) {
    return callerEngine.deployedForm(bearer(), checked(taskId));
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
          caseAccessService.callerUsername(),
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
