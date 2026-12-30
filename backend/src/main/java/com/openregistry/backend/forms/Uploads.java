package com.openregistry.backend.forms;

import com.openregistry.backend.documents.PendingKeys;
import com.openregistry.backend.forms.FormValues.BadValues;
import java.util.Map;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Refuses a form value that names somebody else's staged upload, or a file name the document
 * service would refuse later, when the applicant can no longer correct it (docs/security.md rule
 * 6).
 */
final class Uploads {

  private static final String KEY = "pendingKey";
  private static final int MAX_FILENAME = 255;
  private static final ObjectMapper JSON = new ObjectMapper();

  private Uploads() {}

  static void requireOwn(JsonNode values, String user) {
    for (Map.Entry<String, JsonNode> field : values.properties()) {
      check(field.getKey(), field.getValue(), user);
    }
  }

  private static void check(String field, JsonNode value, String user) {
    if (value.isString()) {
      checkText(field, value.asString(), user);
      return;
    }
    JsonNode key = value.path(KEY);
    if (!key.isMissingNode() && !key.isNull()) {
      if (!key.isString() || !PendingKeys.isOf(key.asString(), user)) {
        throw new BadValues("field '" + field + "' names an upload that is not yours");
      }
      String filename = value.path("filename").asString("");
      if (filename.length() > MAX_FILENAME || filename.chars().anyMatch(Character::isISOControl)) {
        throw new BadValues(
            "field '" + field + "' has a file name that is too long or has a control character");
      }
    }
    for (JsonNode child : value) {
      check(field, child, user);
    }
  }

  /** A text can hold JSON too, which a payload template may read as an upload. */
  private static void checkText(String field, String text, String user) {
    String start = text.stripLeading();
    if (!start.startsWith("{") && !start.startsWith("[")) {
      return;
    }
    JsonNode inside;
    try {
      inside = JSON.readTree(text);
    } catch (JacksonException e) {
      // Another reader may be less strict than this one.
      if (text.contains(KEY) || text.contains("\\u")) {
        throw new BadValues("field '" + field + "' is not valid JSON");
      }
      return;
    }
    check(field, inside, user);
  }
}
