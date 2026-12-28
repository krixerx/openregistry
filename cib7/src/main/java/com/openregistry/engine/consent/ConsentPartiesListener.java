package com.openregistry.engine.consent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.openregistry.engine.links.CapabilityLinks;
import java.time.Instant;
import java.util.Collection;
import org.cibseven.bpm.engine.delegate.DelegateExecution;
import org.cibseven.bpm.engine.delegate.DelegateTask;
import org.cibseven.bpm.engine.delegate.Expression;
import org.cibseven.bpm.engine.delegate.TaskListener;
import org.cibseven.spin.plugin.variable.SpinValues;

/**
 * Rebuilds the co-signing state from the submitted list: new party ids, confirmations reset and a
 * new round, so earlier links stop working (docs/security.md rule 3).
 */
public class ConsentPartiesListener implements TaskListener {

  static final int MAX_NAME = 200;
  static final int MAX_EMAIL = 254;

  /** Not written any more; removed so that a client cannot leave one. */
  private static final String LEGACY_APPLICANT_TOKEN = "applicantToken";

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private Expression partiesVariable;
  private Expression confirmationsVariable;
  private Expression rejectedVariable;
  private Expression sentVariable;
  private Expression partiesFromRecord;

  @Override
  public void notify(DelegateTask task) {
    DelegateExecution execution = task.getExecution();
    String parties = name(partiesVariable, task);
    String confirmations = name(confirmationsVariable, task);

    boolean fromRecord =
        partiesFromRecord != null
            && Boolean.parseBoolean(String.valueOf(partiesFromRecord.getValue(task)));
    ObjectNode initial = MAPPER.createObjectNode();
    ObjectNode applicant = initial.putObject(CapabilityLinks.APPLICANT_PARTY);
    applicant.put("status", "approved");
    applicant.put("signedAt", Instant.now().toString());

    if (!fromRecord) {
      ArrayNode sanitized = sanitize(execution.getVariable(parties));
      execution.setVariable(parties, SpinValues.jsonValue(sanitized.toString()).create());
    }
    execution.setVariable(confirmations, SpinValues.jsonValue(initial.toString()).create());
    execution.setVariable(CapabilityLinks.ROUND_VARIABLE, System.currentTimeMillis());
    execution.setVariable(name(rejectedVariable, task), false);
    execution.setVariable(name(sentVariable, task), false);
    if (execution.hasVariable(LEGACY_APPLICANT_TOKEN)) {
      execution.removeVariable(LEGACY_APPLICANT_TOKEN);
    }
  }

  /**
   * Keeps only name and email, and drops an entry without both, which only a client that skipped
   * the form can send.
   */
  static ArrayNode sanitize(Object raw) {
    ArrayNode out = MAPPER.createArrayNode();
    JsonNode parsed = parse(raw);
    if (parsed == null || !parsed.isArray()) {
      return out;
    }
    int next = 1;
    for (JsonNode entry : parsed) {
      String name = text(entry, "name", MAX_NAME);
      String email = text(entry, "email", MAX_EMAIL);
      if (name.isEmpty() || email.isEmpty()) {
        continue;
      }
      ObjectNode party = out.addObject();
      party.put("partyId", "p" + next++);
      party.put("name", name);
      party.put("email", email);
    }
    return out;
  }

  private static JsonNode parse(Object raw) {
    if (raw == null) {
      return null;
    }
    try {
      if (raw instanceof Collection<?> || raw instanceof java.util.Map<?, ?>) {
        return MAPPER.valueToTree(raw);
      }
      // Both a SpinJsonNode and a String give the JSON text.
      return MAPPER.readTree(raw.toString());
    } catch (JsonProcessingException | IllegalArgumentException e) {
      return null;
    }
  }

  private static String text(JsonNode entry, String field, int max) {
    JsonNode value = entry.path(field);
    if (!value.isTextual()) {
      return "";
    }
    String trimmed = value.asText().trim();
    return trimmed.length() > max ? trimmed.substring(0, max) : trimmed;
  }

  private static String name(Expression expression, DelegateTask task) {
    if (expression == null) {
      throw new IllegalStateException("ConsentPartiesListener is missing a field");
    }
    return String.valueOf(expression.getValue(task));
  }
}
