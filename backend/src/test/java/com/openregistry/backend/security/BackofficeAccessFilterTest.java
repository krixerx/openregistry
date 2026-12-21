package com.openregistry.backend.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/** The filter alone: which roles survive, and how a proven request is marked. */
class BackofficeAccessFilterTest {

  @AfterEach
  void clear() {
    SecurityContextHolder.clearContext();
  }

  private static void caller(String role) {
    Jwt jwt =
        Jwt.withTokenValue("t")
            .header("alg", "none")
            .claim("preferred_username", "someone")
            .claim("azp", Backoffice.CLIENT)
            .issuedAt(Instant.now())
            .expiresAt(Instant.now().plusSeconds(60))
            .build();
    SecurityContextHolder.getContext()
        .setAuthentication(
            new JwtAuthenticationToken(
                jwt,
                List.of(
                    new SimpleGrantedAuthority("ROLE_" + role),
                    new SimpleGrantedAuthority("ROLE_applicant"))));
  }

  private static MockHttpServletRequest withHeader(String presented) {
    MockHttpServletRequest request = new MockHttpServletRequest();
    if (presented != null) {
      request.addHeader(BackofficeAccessFilter.INGRESS_HEADER, presented);
    }
    return request;
  }

  private static MockHttpServletResponse run(
      String configured, String presented, MockHttpServletRequest request) throws Exception {
    if (presented != null) {
      request.addHeader(BackofficeAccessFilter.INGRESS_HEADER, presented);
    }
    MockHttpServletResponse response = new MockHttpServletResponse();
    new BackofficeAccessFilter(Backoffice.CLIENT, Set.of("civil-servant"), configured)
        .doFilter(request, response, new MockFilterChain());
    return response;
  }

  @Test
  void aBlankConfiguredTokenLeavesNoStaffRole() throws Exception {
    caller("civil-servant");
    for (String presented : new String[] {null, ""}) {
      MockFilterChain chain = new MockFilterChain();
      new BackofficeAccessFilter(Backoffice.CLIENT, Set.of("civil-servant"), "")
          .doFilter(withHeader(presented), new MockHttpServletResponse(), chain);
      assertThat(SecurityContextHolder.getContext().getAuthentication().getAuthorities())
          .extracting(GrantedAuthority::getAuthority)
          .doesNotContain("ROLE_civil-servant")
          .contains("ROLE_applicant");
      caller("civil-servant");
    }
  }

  @Test
  void theRightTokenKeepsTheStaffRole() throws Exception {
    caller("civil-servant");
    new BackofficeAccessFilter(Backoffice.CLIENT, Set.of("civil-servant"), "token")
        .doFilter(withHeader("token"), new MockHttpServletResponse(), new MockFilterChain());
    assertThat(SecurityContextHolder.getContext().getAuthentication().getAuthorities())
        .extracting(GrantedAuthority::getAuthority)
        .contains("ROLE_civil-servant");
  }

  @Test
  void aProvenRequestIsMarkedForTheEngineCall() throws Exception {
    caller("applicant");
    MockHttpServletRequest proven = new MockHttpServletRequest();
    assertThat(run("token", "token", proven).getStatus()).isEqualTo(200);
    assertThat(proven.getAttribute(BackofficeAccessFilter.THROUGH_BACKOFFICE)).isEqualTo(true);

    MockHttpServletRequest unproven = new MockHttpServletRequest();
    assertThat(run("token", "wrong", unproven).getStatus()).isEqualTo(200);
    assertThat(unproven.getAttribute(BackofficeAccessFilter.THROUGH_BACKOFFICE)).isNull();
  }
}
