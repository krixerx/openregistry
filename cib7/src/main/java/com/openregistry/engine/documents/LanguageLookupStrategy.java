package com.openregistry.engine.documents;

import freemarker.cache.TemplateLookupContext;
import freemarker.cache.TemplateLookupResult;
import freemarker.cache.TemplateLookupStrategy;
import java.io.IOException;

/**
 * Picks the {@code <name>_<lang>} file without changing the locale, which would change number
 * formats. A missing one fails, except for a shared partial ({@code _} prefix).
 */
final class LanguageLookupStrategy extends TemplateLookupStrategy {

  @Override
  public TemplateLookupResult lookup(TemplateLookupContext context) throws IOException {
    String name = context.getTemplateName();
    if (!(context.getCustomLookupCondition() instanceof String language)) {
      return context.lookupWithAcquisitionStrategy(name);
    }
    TemplateLookupResult variant = context.lookupWithAcquisitionStrategy(variant(name, language));
    if (variant.isPositive() || !isPartial(name)) {
      return variant;
    }
    return context.lookupWithAcquisitionStrategy(name);
  }

  static String variant(String name, String language) {
    int dot = name.lastIndexOf('.');
    if (dot <= name.lastIndexOf('/')) {
      return name + "_" + language;
    }
    return name.substring(0, dot) + "_" + language + name.substring(dot);
  }

  static boolean isPartial(String name) {
    return name.substring(name.lastIndexOf('/') + 1).startsWith("_");
  }
}
