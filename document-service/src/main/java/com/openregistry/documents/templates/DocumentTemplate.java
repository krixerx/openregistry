package com.openregistry.documents.templates;

import com.networknt.schema.Error;
import com.networknt.schema.Schema;
import com.openregistry.documents.config.Caller;
import com.openregistry.documents.records.OwnerType;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * An approved template: who may use it, for whom, and what data it takes. {@code markColour} is
 * null for a document without a QR code and rosette.
 */
public record DocumentTemplate(
    String name,
    String category,
    Set<Caller> callers,
    Set<OwnerType> owners,
    String markColour,
    Map<String, String> filenames,
    Schema schema) {

  static final String DEFAULT_LANGUAGE = "en";

  static final Pattern FIELD = Pattern.compile("\\{([A-Za-z.]+)}");
  private static final Pattern NOT_IN_A_FILE_NAME = Pattern.compile("[\\\\/:*?\"<>|\\p{Cntrl}]");
  private static final Pattern SAFE_NAME = Pattern.compile("[A-Za-z0-9_-]{1,64}");
  private static final int MAX_FIELD = 100;

  public Set<String> languages() {
    return filenames.keySet();
  }

  /** The Typst file, without its ending. */
  public String file(String language) {
    return DEFAULT_LANGUAGE.equals(language) ? name : name + "_" + language;
  }

  public String filename(String language, JsonNode data) {
    return FIELD
        .matcher(filenames.get(language))
        .replaceAll(
            field ->
                Matcher.quoteReplacement(
                    cleaned(data.at("/" + field.group(1).replace('.', '/')).asString(""))));
  }

  private static String cleaned(String value) {
    String clean = NOT_IN_A_FILE_NAME.matcher(value).replaceAll("_");
    return clean.codePointCount(0, clean.length()) <= MAX_FIELD
        ? clean
        : clean.substring(0, clean.offsetByCodePoints(0, MAX_FIELD));
  }

  /** The fields that are missing, unknown or wrong, by name only. */
  public List<String> invalidFields(JsonNode data) {
    return schema.validate(data).stream().map(DocumentTemplate::field).distinct().sorted().toList();
  }

  private static String field(Error error) {
    StringBuilder path = new StringBuilder();
    for (int i = 0; i < error.getInstanceLocation().getNameCount(); i++) {
      append(path, String.valueOf(error.getInstanceLocation().getElement(i)));
    }
    if (error.getProperty() != null) {
      append(path, error.getProperty());
    }
    return path.isEmpty() ? "data" : path.toString();
  }

  /** An unknown field's name is the caller's own text. */
  private static void append(StringBuilder path, String name) {
    path.append(path.isEmpty() ? "" : ".").append(SAFE_NAME.matcher(name).matches() ? name : "?");
  }
}
