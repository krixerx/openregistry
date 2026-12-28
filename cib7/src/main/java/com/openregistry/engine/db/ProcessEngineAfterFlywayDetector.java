package com.openregistry.engine.db;

import java.util.Set;
import org.cibseven.bpm.engine.ProcessEngine;
import org.cibseven.bpm.engine.spring.ProcessEngineFactoryBean;
import org.springframework.boot.sql.init.dependency.AbstractBeansOfTypeDependsOnDatabaseInitializationDetector;

/**
 * Makes the engine wait for Flyway, or it could start before its tables exist. Registered in {@code
 * META-INF/spring.factories}.
 */
public class ProcessEngineAfterFlywayDetector
    extends AbstractBeansOfTypeDependsOnDatabaseInitializationDetector {

  @Override
  protected Set<Class<?>> getDependsOnDatabaseInitializationBeanTypes() {
    return Set.of(ProcessEngine.class, ProcessEngineFactoryBean.class);
  }
}
