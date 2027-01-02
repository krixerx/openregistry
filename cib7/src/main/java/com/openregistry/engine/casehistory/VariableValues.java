package com.openregistry.engine.casehistory;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Optional;
import org.cibseven.bpm.engine.impl.history.event.HistoricVariableUpdateEventEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;

/** Turns a stored variable value into JSON, and drops types it does not know. */
final class VariableValues {

  private static final Logger LOG = LoggerFactory.getLogger(VariableValues.class);
  private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

  private VariableValues() {}

  static Optional<JsonNode> toJson(HistoricVariableUpdateEventEntity event, JsonMapper jsonMapper) {
    String serializer = event.getSerializerName();
    if (serializer == null) {
      return Optional.of(NODES.nullNode());
    }
    return switch (serializer) {
      case "null" -> Optional.of(NODES.nullNode());
      case "string" -> Optional.of(text(event.getTextValue()));
      case "boolean" ->
          Optional.of(
              event.getLongValue() == null
                  ? NODES.nullNode()
                  : NODES.booleanNode(event.getLongValue() == 1L));
      case "integer", "long", "short" ->
          Optional.of(
              event.getLongValue() == null
                  ? NODES.nullNode()
                  : NODES.numberNode(event.getLongValue()));
      case "double" ->
          Optional.of(
              event.getDoubleValue() == null
                  ? NODES.nullNode()
                  : NODES.numberNode(event.getDoubleValue()));
      case "date" ->
          Optional.of(
              event.getLongValue() == null
                  ? NODES.nullNode()
                  : NODES.stringNode(Instant.ofEpochMilli(event.getLongValue()).toString()));
      case "json", "spin://application/json", "bytes" -> parsed(event, jsonMapper);
      case "file" -> Optional.of(NODES.objectNode().put("fileName", event.getTextValue()));
      default -> {
        LOG.debug(
            "Variable '{}' has serializer '{}', which case events do not carry",
            event.getVariableName(),
            serializer);
        yield Optional.empty();
      }
    };
  }

  private static JsonNode text(String value) {
    return value == null ? NODES.nullNode() : NODES.stringNode(value);
  }

  /** Large JSON variables are stored as bytes; other bytes are dropped. */
  private static Optional<JsonNode> parsed(
      HistoricVariableUpdateEventEntity event, JsonMapper jsonMapper) {
    byte[] bytes = event.getByteValue();
    if (bytes == null) {
      return Optional.of(NODES.nullNode());
    }
    try {
      return Optional.of(jsonMapper.readTree(new String(bytes, StandardCharsets.UTF_8)));
    } catch (JacksonException e) {
      LOG.debug("Variable '{}' does not hold JSON; not carried", event.getVariableName());
      return Optional.empty();
    }
  }
}
