package com.openregistry.engine.policy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.cibseven.bpm.engine.IdentityService;
import org.cibseven.bpm.engine.impl.identity.Authentication;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/** The filter alone: a blank configured ingress token serves no back-office group member. */
class BackofficeAccessFilterUnitTest {

  @AfterEach
  void clear() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void aBlankConfiguredTokenServesNoBackofficeMember() throws Exception {
    Jwt jwt =
        Jwt.withTokenValue("t")
            .header("alg", "none")
            .claim("azp", "openregistry-backoffice")
            .issuedAt(Instant.now())
            .expiresAt(Instant.now().plusSeconds(60))
            .build();
    SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    IdentityService identity = mock(IdentityService.class);
    when(identity.getCurrentAuthentication())
        .thenReturn(new Authentication("homer", List.of("civil-servant")));
    BackofficeAccessFilter filter =
        new BackofficeAccessFilter(
            identity, "openregistry-backoffice", Set.of("civil-servant"), "");

    for (String presented : new String[] {null, ""}) {
      MockHttpServletRequest request = new MockHttpServletRequest("GET", "/engine-rest/task");
      if (presented != null) {
        request.addHeader(BackofficeAccessFilter.INGRESS_HEADER, presented);
      }
      MockHttpServletResponse response = new MockHttpServletResponse();
      filter.doFilter(request, response, new MockFilterChain());
      assertEquals(403, response.getStatus());
      assertTrue(response.getContentAsString().contains("BackofficeAccessViolation"));
    }
  }
}
