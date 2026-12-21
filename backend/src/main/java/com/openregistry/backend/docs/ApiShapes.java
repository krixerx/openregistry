package com.openregistry.backend.docs;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.AdditionalPropertiesValue;
import java.util.List;
import java.util.Map;

/**
 * The JSON shapes of citizen API answers and bodies that their controllers build as maps or JSON
 * nodes, so the OpenAPI description can name them. Used only in the description.
 */
public final class ApiShapes {

  private ApiShapes() {}

  @Schema(
      name = "TypedValue",
      description = "One variable as the engine types it. Object, Bytes and File are refused.")
  public record TypedValue(
      @Schema(
              description =
                  "The value: a string, number, boolean, or for type Json a JSON value or a string"
                      + " holding one.")
          Object value,
      @Schema(
              requiredMode = Schema.RequiredMode.REQUIRED,
              allowableValues = {"String", "Integer", "Long", "Double", "Boolean", "Json"})
          String type) {}

  @Schema(
      name = "FormSubmission",
      description =
          "The values of a form, by variable name. Which names a form accepts, and which values,"
              + " comes from the service's form (GET /api/tasks/{taskId}/form) and its schema; a"
              + " name the form does not hold is refused with 403 not_writable.")
  public record FormSubmission(Map<String, TypedValue> variables) {}

  @Schema(name = "StartedCase", description = "The case a start opened.")
  public record StartedCase(@Schema(description = "The case's process instance id.") String id) {}

  @Schema(name = "TaskFormValues", description = "The values a task's form renders with.")
  public record TaskFormValues(
      @Schema(
              description =
                  "Plain values by field name: the task's variables and the case record fields the"
                      + " form reads, the saved draft's where there is one.",
              additionalProperties = AdditionalPropertiesValue.TRUE)
          Map<String, Object> values,
      @Schema(description = "True when the values include a saved draft.") boolean draft) {}

  @Schema(name = "CaseFormValues", description = "The read-only values of a case.")
  public record CaseFormValues(
      @Schema(
              description =
                  "Plain values by field name: the case's history data and, when a form is named,"
                      + " the submitted case record fields that form reads.",
              additionalProperties = AdditionalPropertiesValue.TRUE)
          Map<String, Object> values) {}

  @Schema(
      name = "AlreadySubmitted",
      description =
          "The task was already completed by the caller with this submission, as when an earlier"
              + " answer was lost.")
  public record AlreadySubmitted(@Schema(allowableValues = "already_submitted") String status) {}

  @Schema(
      name = "CamundaForm",
      description =
          "A Camunda form JSON document (form-js schema) as deployed with the service: its"
              + " components carry the fields, labels and validation, and the openregistry"
              + " extension the texts in every language.",
      additionalProperties = AdditionalPropertiesValue.TRUE)
  public record CamundaForm(
      @Schema(description = "The form id, as a task's camundaFormRef.key names it.") String id,
      @Schema(example = "default") String type,
      Integer schemaVersion,
      @Schema(description = "The form's fields and layout elements, in order.")
          List<Map<String, Object>> components) {}
}
