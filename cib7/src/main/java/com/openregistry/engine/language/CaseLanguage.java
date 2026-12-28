package com.openregistry.engine.language;

import java.util.List;
import java.util.Locale;

/** The language of a case, chosen once at start (docs/cib7.md, "The case language"). */
public final class CaseLanguage {

  public static final String VARIABLE = "caseLanguage";

  private CaseLanguage() {}

  /**
   * Matches the primary subtag, so {@code es-CO} is {@code es}; anything else gives the first of
   * {@code languages}.
   */
  public static String resolve(String acceptLanguage, List<String> languages) {
    String fallback = languages.get(0);
    if (acceptLanguage == null || acceptLanguage.isBlank()) {
      return fallback;
    }
    List<Locale.LanguageRange> ranges;
    try {
      ranges = Locale.LanguageRange.parse(acceptLanguage);
    } catch (IllegalArgumentException e) {
      return fallback;
    }
    for (Locale.LanguageRange range : ranges) {
      if (range.getWeight() <= 0) {
        continue;
      }
      String tag = range.getRange();
      int dash = tag.indexOf('-');
      String primary = (dash < 0 ? tag : tag.substring(0, dash)).toLowerCase(Locale.ROOT);
      if (languages.contains(primary)) {
        return primary;
      }
    }
    return fallback;
  }
}
