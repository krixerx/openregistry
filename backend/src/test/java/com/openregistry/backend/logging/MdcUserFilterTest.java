package com.openregistry.backend.logging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/**
 * The user name is on the log lines of the request and gone after it. A fault here would show
 * nowhere else.
 */
class MdcUserFilterTest {

  private static final String USER_NAME_ATTRIBUTE = "preferred_username";

  private final HttpServletRequest request = mock(HttpServletRequest.class);
  private final HttpServletResponse response = mock(HttpServletResponse.class);
  private final MdcUserFilter mdcUserFilter = new MdcUserFilter(USER_NAME_ATTRIBUTE);

  @AfterEach
  void clear() {
    SecurityContextHolder.clearContext();
    MDC.clear();
  }

  @Test
  void putsTheJwtUsernameInTheMdcForTheDurationOfTheRequest() throws Exception {
    SecurityContextHolder.getContext().setAuthentication(jwtToken("bart"));

    assertEquals("bart", userIdSeenBy(mdcUserFilter));
  }

  @Test
  void fallsBackToThePrincipalNameWhenTheClaimIsAbsent() throws Exception {
    Jwt jwt =
        Jwt.withTokenValue("token")
            .header("alg", "none")
            .claim("sub", "service-account-openregistry-business")
            .build();
    SecurityContextHolder.getContext()
        .setAuthentication(new JwtAuthenticationToken(jwt, AuthorityUtils.NO_AUTHORITIES));

    assertEquals("service-account-openregistry-business", userIdSeenBy(mdcUserFilter));
  }

  @Test
  void logsNoUserForAnAnonymousRequest() throws Exception {
    SecurityContextHolder.getContext()
        .setAuthentication(
            new AnonymousAuthenticationToken(
                "key", "anonymousUser", AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS")));

    assertNull(userIdSeenBy(mdcUserFilter));
  }

  @Test
  void logsNoUserWhenThereIsNoAuthenticationAtAll() throws Exception {
    assertNull(userIdSeenBy(mdcUserFilter));
  }

  @Test
  void clearsTheMdcAfterTheRequest() throws Exception {
    SecurityContextHolder.getContext().setAuthentication(jwtToken("homer"));

    mdcUserFilter.doFilter(request, response, mock(FilterChain.class));

    assertNull(MDC.get(MdcUserFilter.USER_ID));
  }

  @Test
  void clearsTheMdcEvenWhenTheChainThrows() {
    SecurityContextHolder.getContext().setAuthentication(jwtToken("homer"));
    FilterChain failing = mock(FilterChain.class);
    try {
      doAnswer(
              invocation -> {
                throw new IllegalStateException("downstream blew up");
              })
          .when(failing)
          .doFilter(request, response);
      mdcUserFilter.doFilter(request, response, failing);
    } catch (Exception expected) {
      // Only the cleanup is tested.
    }

    assertNull(MDC.get(MdcUserFilter.USER_ID));
  }

  /** What the MDC held while the request ran. */
  private String userIdSeenBy(MdcUserFilter mdcUserFilter) throws Exception {
    String[] seen = new String[1];
    FilterChain chain = mock(FilterChain.class);
    doAnswer(
            invocation -> {
              seen[0] = MDC.get(MdcUserFilter.USER_ID);
              return null;
            })
        .when(chain)
        .doFilter(request, response);

    mdcUserFilter.doFilter(request, response, chain);
    return seen[0];
  }

  private static JwtAuthenticationToken jwtToken(String username) {
    Jwt jwt =
        Jwt.withTokenValue("token")
            .header("alg", "none")
            .claims(claims -> claims.putAll(Map.of(USER_NAME_ATTRIBUTE, username, "sub", "uuid")))
            .build();
    return new JwtAuthenticationToken(jwt, AuthorityUtils.NO_AUTHORITIES);
  }
}
