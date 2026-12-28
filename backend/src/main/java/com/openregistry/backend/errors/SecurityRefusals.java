package com.openregistry.backend.errors;

import org.springframework.http.HttpStatus;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;

/**
 * Gives Spring Security's refusals the {@link ApiError} body. Its own handler runs first, for the
 * status and {@code WWW-Authenticate}.
 */
public final class SecurityRefusals {

  private SecurityRefusals() {}

  public static AuthenticationEntryPoint entryPoint(AuthenticationEntryPoint delegate) {
    return (request, response, ex) -> {
      delegate.commence(request, response, ex);
      ApiError.write(response, HttpStatus.valueOf(response.getStatus()));
    };
  }

  public static AccessDeniedHandler accessDenied(AccessDeniedHandler delegate) {
    return (request, response, ex) -> {
      delegate.handle(request, response, ex);
      ApiError.write(response, HttpStatus.valueOf(response.getStatus()));
    };
  }

  public static AuthenticationEntryPoint denied() {
    return (request, response, ex) -> ApiError.write(response, HttpStatus.FORBIDDEN);
  }

  public static AccessDeniedHandler deniedHandler() {
    return (request, response, ex) -> ApiError.write(response, HttpStatus.FORBIDDEN);
  }
}
