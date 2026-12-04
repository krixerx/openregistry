package com.openregistry.backend.errors;

import org.springframework.http.HttpStatus;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;

/**
 * Spring Security's refusals with the {@link ApiError} body. The Bearer handlers only set the
 * status and {@code WWW-Authenticate}, so the delegate runs first and the body follows.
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

  /** The deny-all chain's answer to every request, signed in or not. */
  public static AuthenticationEntryPoint denied() {
    return (request, response, ex) -> ApiError.write(response, HttpStatus.FORBIDDEN);
  }

  public static AccessDeniedHandler deniedHandler() {
    return (request, response, ex) -> ApiError.write(response, HttpStatus.FORBIDDEN);
  }
}
