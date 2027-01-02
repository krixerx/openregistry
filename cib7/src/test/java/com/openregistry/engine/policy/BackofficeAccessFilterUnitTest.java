package com.openregistry.engine.policy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.cibseven.bpm.engine.IdentityService;
import org.cibseven.bpm.engine.TaskService;
import org.cibseven.bpm.engine.impl.identity.Authentication;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/** The filter alone: a blank configured ingress token leaves no back-office group. */
class BackofficeAccessFilterUnitTest {

  @AfterEach
  void clear() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void aBlankConfiguredTokenLeavesNoBackofficeGroup() throws Exception {
    Jwt jwt =
        Jwt.withTokenValue("t")
            .header("alg", "none")
            .claim("azp", "openregistry-backoffice")
            .issuedAt(Instant.now())
            .expiresAt(Instant.now().plusSeconds(60))
            .build();
    SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    IdentityService identityService = mock(IdentityService.class);
    when(identityService.getCurrentAuthentication())
        .thenReturn(new Authentication("homer", List.of("civil-servant", "applicant")));
    BackofficeAccessFilter backofficeAccessFilter =
        new BackofficeAccessFilter(
            identityService,
            mock(TaskService.class),
            "openregistry-backoffice",
            Set.of("civil-servant"),
            "");

    for (String presented : new String[] {null, ""}) {
      MockHttpServletRequest request = new MockHttpServletRequest("GET", "/engine-rest/task");
      if (presented != null) {
        request.addHeader(BackofficeAccessFilter.INGRESS_HEADER, presented);
      }
      MockHttpServletResponse response = new MockHttpServletResponse();
      backofficeAccessFilter.doFilter(request, response, new MockFilterChain());
      assertEquals(200, response.getStatus());
    }
    verify(identityService, times(2))
        .setAuthentication(eq("homer"), eq(List.of("applicant")), any());
  }
}
