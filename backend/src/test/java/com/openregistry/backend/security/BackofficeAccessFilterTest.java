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
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/** The filter alone: what a blank configured token and a proven request do. */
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
            new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority("ROLE_" + role))));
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
  void aBlankConfiguredTokenServesNoStaffMember() throws Exception {
    caller("civil-servant");
    for (String presented : new String[] {null, ""}) {
      MockHttpServletResponse response = run("", presented, new MockHttpServletRequest());
      assertThat(response.getStatus()).isEqualTo(403);
      assertThat(response.getContentAsString()).contains("backoffice_only");
    }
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
