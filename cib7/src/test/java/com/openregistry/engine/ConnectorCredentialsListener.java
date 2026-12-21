package com.openregistry.engine;

import org.springframework.test.context.TestContext;
import org.springframework.test.context.support.AbstractTestExecutionListener;

/**
 * Gives the http-connector back to the credentials interceptor of the context a test class runs in.
 * The connector is one JVM-wide object that the last engine to start claims, so a cached context
 * reused after another one started would otherwise send that other context's credentials.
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
