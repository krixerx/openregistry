package com.openregistry.engine;

import org.springframework.test.context.TestContext;
import org.springframework.test.context.support.AbstractTestExecutionListener;

/**
 * Gives the http-connector back to this test's context: the JVM has one, and the last engine to
 * start claims it.
 */
public class ConnectorCredentialsListener extends AbstractTestExecutionListener {

  @Override
  public void prepareTestInstance(TestContext testContext) {
    testContext
        .getApplicationContext()
        .getBeanProvider(OutboundCredentialsInterceptor.class)
        .ifAvailable(OutboundCredentialsInterceptor::install);
  }
}
