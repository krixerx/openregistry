package com.openregistry.backend.security;

import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.context.support.WebApplicationContextUtils;

/**
 * Makes test requests look as if they came through the back office. Reads the ingress token from
 * the running application, so an environment variable cannot break it.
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
