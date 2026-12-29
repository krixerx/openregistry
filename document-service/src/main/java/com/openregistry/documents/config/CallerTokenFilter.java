package com.openregistry.documents.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/** Turns the bearer token of a request into its {@link Caller}. */
class CallerTokenFilter extends OncePerRequestFilter {

  private static final String BEARER = "Bearer ";

  private final CallerTokens tokens;

  CallerTokenFilter(CallerTokens tokens) {
    this.tokens = tokens;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    Caller caller = callerOf(request.getHeader(HttpHeaders.AUTHORIZATION));
    if (caller != null) {
      SecurityContext context = SecurityContextHolder.createEmptyContext();
      context.setAuthentication(
          UsernamePasswordAuthenticationToken.authenticated(
              caller, null, AuthorityUtils.createAuthorityList("ROLE_" + caller.name())));
      SecurityContextHolder.setContext(context);
    }
    chain.doFilter(request, response);
  }

  private Caller callerOf(String header) {
    if (header == null || !header.startsWith(BEARER)) {
      return null;
    }
    String token = header.substring(BEARER.length());
    boolean engine = sameToken(token, tokens.engineToken());
    boolean backend = sameToken(token, tokens.backendToken());
    if (engine) {
      return Caller.ENGINE;
    }
    return backend ? Caller.BACKEND : null;
  }

  /** Takes the same time for any input, so a caller cannot guess the token piece by piece. */
  private static boolean sameToken(String a, String b) {
    return MessageDigest.isEqual(
        a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
  }
}
