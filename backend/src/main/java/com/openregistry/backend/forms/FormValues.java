package com.openregistry.backend.forms;

import java.util.Collection;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.NullNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Engine typed variables ({@code {"value", "type"}}) and the plain values the value schemas, the
 * case record and the form renderer use, converted the way the engine's own policy filter does.
 */
final class FormValues {

  private static final ObjectMapper JSON = new ObjectMapper();

  private FormValues() {}

  /** A submission's values as one plain object; refuses what is not a typed variable. */
  static ObjectNode values(JsonNode typedVariables) {
    ObjectNode values = JSON.createObjectNode();
    if (typedVariables == null || typedVariables.isNull() || typedVariables.isMissingNode()) {
      return values;
    }
    if (!typedVariables.isObject()) {
      throw new BadValues("variables must be a JSON object");
    }
    for (Map.Entry<String, JsonNode> entry : typedVariables.properties()) {
      JsonNode typed = entry.getValue();
      if (!typed.isObject()) {
        throw new BadValues("variable '" + entry.getKey() + "' must be a JSON object");
      }
      String type = typed.path("type").asString("");
      if (type.equalsIgnoreCase("Object")
          || type.equalsIgnoreCase("Bytes")
          || type.equalsIgnoreCase("File")) {
        throw new BadValues("variable '" + entry.getKey() + "' has an unsupported type");
      }
      values.set(entry.getKey(), plain(typed));
    }
    return values;
  }

  /** The variables a form sees, as plain values; types a form cannot show are left out. */
  static ObjectNode readable(JsonNode formVariables) {
    ObjectNode values = JSON.createObjectNode();
    for (Map.Entry<String, JsonNode> entry : formVariables.properties()) {
      String type = entry.getValue().path("type").asString("");
      if (type.equalsIgnoreCase("Object")
          || type.equalsIgnoreCase("Bytes")
          || type.equalsIgnoreCase("File")) {
        continue;
      }
      try {
        values.set(entry.getKey(), plain(entry.getValue()));
      } catch (BadValues e) {
        // An unparsable Json variable is not shown rather than failing the whole form.
      }
    }
    return values;
  }

  /** The named variables of a submission, still typed, for the engine. */
  static ObjectNode typedSubset(JsonNode typedVariables, Collection<String> names) {
    ObjectNode subset = JSON.createObjectNode();
    if (typedVariables != null && typedVariables.isObject()) {
      for (String name : names) {
        if (typedVariables.has(name)) {
          subset.set(name, typedVariables.get(name));
        }
      }
    }
    return subset;
  }

  /** The named fields of a plain object, absent ones left out. */
  static ObjectNode subset(ObjectNode values, Collection<String> names) {
    ObjectNode subset = JSON.createObjectNode();
    for (String name : names) {
      if (values.has(name)) {
        subset.set(name, values.get(name));
      }
    }
    return subset;
  }

  private static JsonNode plain(JsonNode typed) {
    JsonNode value = typed.path("value");
    if (value.isMissingNode()) {
      return NullNode.getInstance();
    }
    if (typed.path("type").asString("").equalsIgnoreCase("Json") && value.isString()) {
      try {
        return JSON.readTree(value.asString());
      } catch (RuntimeException e) {
        throw new BadValues("a Json variable is not valid JSON");
      }
    }
    return value;
  }

  /** A submission that is not a set of typed variables. */
  static final class BadValues extends RuntimeException {
    BadValues(String message) {
      super(message);
    }
  }
}
