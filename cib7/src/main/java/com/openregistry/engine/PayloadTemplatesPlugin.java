package com.openregistry.engine;

import freemarker.core.TemplateClassResolver;
import freemarker.template.Configuration;
import javax.script.ScriptEngine;
import javax.script.ScriptEngineManager;
import org.cibseven.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.cibseven.templateengines.FreeMarkerScriptEngine;
import org.cibseven.templateengines.FreeMarkerScriptEngineFactory;
import org.springframework.stereotype.Component;

/**
 * Refuses {@code ?new} and {@code ?api} in payload templates. The stock engine offers no setting
 * for it, so this registers a script engine factory of its own (docs/cib7.md).
 */
@Component
public class PayloadTemplatesPlugin extends AbstractProcessEnginePlugin {

  @Override
  public void postInit(ProcessEngineConfigurationImpl configuration) {
    ScriptEngineManager manager = configuration.getScriptingEngines().getScriptEngineManager();
    RestrictedFreeMarkerFactory factory = new RestrictedFreeMarkerFactory();
    for (String name : factory.getNames()) {
      manager.registerEngineName(name, factory);
    }
  }

  /** The FreeMarker configuration of every payload template. */
  static Configuration restrictedConfiguration() {
    // The version of the stock engine, so only the next two settings differ.
    Configuration c = new Configuration(Configuration.VERSION_2_3_29);
    c.setNewBuiltinClassResolver(TemplateClassResolver.ALLOWS_NOTHING_RESOLVER);
    c.setAPIBuiltinEnabled(false);
    return c;
  }

  static final class RestrictedFreeMarkerFactory extends FreeMarkerScriptEngineFactory {
    @Override
    public ScriptEngine getScriptEngine() {
      return new RestrictedFreeMarkerEngine(this);
    }
  }

  static final class RestrictedFreeMarkerEngine extends FreeMarkerScriptEngine {
    RestrictedFreeMarkerEngine(RestrictedFreeMarkerFactory factory) {
      super(factory);
      // The stock initConfiguration() keeps a configuration that is already set.
      this.configuration = restrictedConfiguration();
    }
  }
}
