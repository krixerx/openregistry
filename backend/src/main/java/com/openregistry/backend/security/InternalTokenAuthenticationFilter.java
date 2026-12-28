package com.openregistry.backend.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Lets only the engine into {@code /api/internal/}: every request must carry the shared {@code
 * X-Internal-Token}.
 */
public class InternalTokenAuthenticationFilter extends OncePerRequestFilter {

  static final String HEADER = "X-Internal-Token";

  private final String expectedToken;

  public InternalTokenAuthenticationFilter(String expectedToken) {
    this.expectedToken = expectedToken;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String supplied = request.getHeader(HEADER);
    if (supplied == null || !constantTimeEquals(supplied, expectedToken)) {
      response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
      response.setContentType("application/json");
      response
          .getWriter()
          .write(
              "{\"code\":\"invalid_internal_token\",\"message\":\"X-Internal-Token missing or invalid.\"}");
      return;
    }
    chain.doFilter(request, response);
  }

  /** Takes the same time for any input, so a caller cannot guess the token piece by piece. */
  private static boolean constantTimeEquals(String a, String b) {
    return MessageDigest.isEqual(
        a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
  }
}
