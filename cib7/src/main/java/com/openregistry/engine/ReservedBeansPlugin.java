package com.openregistry.engine;

import jakarta.el.CompositeELResolver;
import jakarta.el.ELContext;
import jakarta.el.ELResolver;
import jakarta.el.PropertyNotWritableException;
import java.util.AbstractMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.cibseven.bpm.engine.delegate.VariableScope;
import org.cibseven.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.cibseven.bpm.engine.impl.scripting.engine.Resolver;
import org.cibseven.bpm.engine.impl.scripting.engine.ResolverFactory;
import org.cibseven.bpm.engine.spring.SpringExpressionManager;
import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Component;

/**
 * Lets BPMN and templates reach only the beans in {@link #RESERVED_NAMES}, and puts these before
 * process variables of the same name (docs/cib7.md).
 */
@Component
public class ReservedBeansPlugin extends AbstractProcessEnginePlugin {

  /** A bean used in BPMN or a template must be listed here. */
  public static final Set<String> RESERVED_NAMES =
      Set.of(
          "patchbayBaseUrl",
          "backendBaseUrl",
          "registryBaseUrl",
          "documentsBaseUrl",
          "frontendBaseUrl",
          "pdf",
          "links",
          "documents",
          "records",
          "caseOwner");

  private final ApplicationContext applicationContext;

  public ReservedBeansPlugin(ApplicationContext applicationContext) {
    this.applicationContext = applicationContext;
  }

  /**
   * Runs before the engine registers its functions, such as Spin's {@code S()}, so they land on
   * this manager.
   */
  @Override
  public void preInit(ProcessEngineConfigurationImpl configuration) {
    configuration.setBeans(new ReservedBeansMap(applicationContext));
    configuration.setExpressionManager(
        new ReservedFirstExpressionManager(applicationContext, configuration.getBeans()));
  }

  @Override
  public void postInit(ProcessEngineConfigurationImpl configuration) {
    List<ResolverFactory> factories =
        configuration.getScriptingEngines().getScriptBindingsFactory().getResolverFactories();
    factories.add(new ReservedBeansResolverFactory(applicationContext));
  }

  /** Looks each bean up on read, so building the engine does not create it early. */
  static final class ReservedBeansMap extends AbstractMap<Object, Object> {

    private final ApplicationContext applicationContext;

    ReservedBeansMap(ApplicationContext applicationContext) {
      this.applicationContext = applicationContext;
    }

    @Override
    public boolean containsKey(Object key) {
      return key instanceof String name && RESERVED_NAMES.contains(name);
    }

    @Override
    public Object get(Object key) {
      return containsKey(key) ? applicationContext.getBean((String) key) : null;
    }

    @Override
    public Set<Object> keySet() {
      return Set.<Object>copyOf(RESERVED_NAMES);
    }

    @Override
    public Set<Entry<Object, Object>> entrySet() {
      Map<Object, Object> beans = new HashMap<>();
      RESERVED_NAMES.forEach(name -> beans.put(name, applicationContext.getBean(name)));
      return Set.copyOf(beans.entrySet());
    }
  }

  static final class ReservedFirstExpressionManager extends SpringExpressionManager {

    ReservedFirstExpressionManager(
        ApplicationContext applicationContext, Map<Object, Object> beans) {
      super(applicationContext, beans);
    }

    @Override
    protected ELResolver createElResolver() {
      CompositeELResolver resolver = new CompositeELResolver();
      resolver.add(new ReservedBeansElResolver(applicationContext));
      resolver.add(super.createElResolver());
      return resolver;
    }
  }

  static final class ReservedBeansElResolver extends ELResolver {

    private final ApplicationContext applicationContext;

    ReservedBeansElResolver(ApplicationContext applicationContext) {
      this.applicationContext = applicationContext;
    }

    private static boolean reserved(Object base, Object property) {
      return base == null && property instanceof String name && RESERVED_NAMES.contains(name);
    }

    @Override
    public Object getValue(ELContext context, Object base, Object property) {
      if (!reserved(base, property)) {
        return null;
      }
      context.setPropertyResolved(true);
      return applicationContext.getBean((String) property);
    }

    @Override
    public Class<?> getType(ELContext context, Object base, Object property) {
      if (!reserved(base, property)) {
        return null;
      }
      context.setPropertyResolved(true);
      return applicationContext.getType((String) property);
    }

    @Override
    public void setValue(ELContext context, Object base, Object property, Object value) {
      if (reserved(base, property)) {
        throw new PropertyNotWritableException("'" + property + "' is a reserved name");
      }
    }

    @Override
    public boolean isReadOnly(ELContext context, Object base, Object property) {
      if (!reserved(base, property)) {
        return false;
      }
      context.setPropertyResolved(true);
      return true;
    }

    @Override
    public Class<?> getCommonPropertyType(ELContext context, Object base) {
      return base == null ? Object.class : null;
    }
  }

  static final class ReservedBeansResolverFactory implements ResolverFactory, Resolver {

    private final ApplicationContext applicationContext;

    ReservedBeansResolverFactory(ApplicationContext applicationContext) {
      this.applicationContext = applicationContext;
    }

    @Override
    public Resolver createResolver(VariableScope variableScope) {
      return this;
    }

    @Override
    public boolean containsKey(Object key) {
      return key instanceof String name && RESERVED_NAMES.contains(name);
    }

    @Override
    public Object get(Object key) {
      return containsKey(key) ? applicationContext.getBean((String) key) : null;
    }

    @Override
    public Set<String> keySet() {
      return RESERVED_NAMES;
    }
  }
}
