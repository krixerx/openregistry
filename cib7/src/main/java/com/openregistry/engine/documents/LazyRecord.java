package com.openregistry.engine.documents;

import freemarker.template.ObjectWrapper;
import freemarker.template.TemplateHashModel;
import freemarker.template.TemplateModel;
import freemarker.template.TemplateModelException;
import java.util.Map;
import java.util.function.Supplier;

/**
 * The case record as a document sees it ({@code record.companyName}), fetched on the first field a
 * document reads, so a document that reads none makes no registry call.
 */
final class LazyRecord implements TemplateHashModel {

  private final Supplier<Map<String, Object>> loader;
  private final ObjectWrapper wrapper;
  private Map<String, Object> fields;

  LazyRecord(Supplier<Map<String, Object>> loader, ObjectWrapper wrapper) {
    this.loader = loader;
    this.wrapper = wrapper;
  }

  @Override
  public TemplateModel get(String key) throws TemplateModelException {
    if (fields == null) {
      fields = loader.get();
    }
    Object value = fields.get(key);
    return value == null ? null : wrapper.wrap(value);
  }

  @Override
  public boolean isEmpty() {
    return false;
  }
}
