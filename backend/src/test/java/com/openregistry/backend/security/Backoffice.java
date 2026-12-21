package com.openregistry.backend.security;

import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.context.support.WebApplicationContextUtils;

/**
 * Test requests that come through the back office: a token issued to the back-office client (add
 * {@link #CLIENT} as {@code azp}) and the ingress token the internal ingress adds, read from the
 * running application so a shell variable cannot make it disagree.
 */
public final class Backoffice {

  public static final String CLIENT = "openregistry-backoffice";

  private Backoffice() {}

  public static RequestPostProcessor through(RequestPostProcessor token) {
    return request -> {
      String ingress =
          WebApplicationContextUtils.getRequiredWebApplicationContext(request.getServletContext())
              .getEnvironment()
              .getRequiredProperty("app.backoffice.ingress-token");
      request.addHeader(BackofficeAccessFilter.INGRESS_HEADER, ingress);
      return token.postProcessRequest(request);
    };
  }
}
