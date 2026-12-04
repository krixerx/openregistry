package com.openregistry.engine.documents;

import freemarker.cache.TemplateLookupContext;
import freemarker.cache.TemplateLookupResult;
import freemarker.cache.TemplateLookupStrategy;
import java.io.IOException;

/**
 * Picks {@code <name>_<lang>.<ext>} for the language passed as the custom lookup condition, leaving
 * the locale at {@code en_US} so numbers do not change (FreeMarker's locale-based lookup would
 * switch number formatting with the file). A missing variant fails, except for a partial ({@code _}
 * prefix), which may stay one shared file. No condition means the base file.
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
