package com.openregistry.backend.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.openregistry.backend.casehistory.CaseHistory;
import com.openregistry.backend.casehistory.CaseHistoryReader;
import com.openregistry.backend.engine.EngineClient;
import com.openregistry.backend.security.CaseAccessService;
import com.openregistry.backend.security.RealmRoleAuthorities;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/**
 * Plain Mockito unit test for the per-case access rule: the case history record decides, and only
 * an id without a record falls back to the engine's runtime. The engine mock answers no history
 * call, because the service has none.
 */
class CaseAccessServiceTest {

  private static final String PI = "pi-1";

  private final CaseHistoryReader records = mock(CaseHistoryReader.class);
  private final EngineClient engine = mock(EngineClient.class);
  private final CaseAccessService service = new CaseAccessService(records, engine);

  @AfterEach
  void clearSecurityContext() {
    SecurityContextHolder.clearContext();
  }

  private static void authenticateAs(String preferredUsername, List<String> realmRoles) {
    Jwt.Builder jwt = Jwt.withTokenValue("t").header("alg", "none").claim("sub", "subject-uuid");
    if (preferredUsername != null) {
      jwt.claim("preferred_username", preferredUsername);
    }
    if (realmRoles != null) {
      jwt.claim("realm_access", Map.of("roles", realmRoles));
    }
    Jwt token = jwt.build();
    SecurityContextHolder.getContext()
        .setAuthentication(
            new JwtAuthenticationToken(token, new RealmRoleAuthorities().convert(token)));
  }

  private void givenRecord(String starter) {
    CaseHistory record = mock(CaseHistory.class);
    when(record.getStartedBy()).thenReturn(starter);
    when(records.find(PI)).thenReturn(Optional.of(record));
  }

  private void givenTombstone() {
    CaseHistory record = mock(CaseHistory.class);
    when(record.isDeleted()).thenReturn(true);
    when(records.find(PI)).thenReturn(Optional.of(record));
  }

  @Test
  void theOperatorOfAnAssistedCaseIsReadFromTheRecordAndNotFromADeletedOne() {
    CaseHistory record = mock(CaseHistory.class);
    when(record.getAssistedBy()).thenReturn("homer");
    when(records.find(PI)).thenReturn(Optional.of(record));
    assertThat(service.assistedByOf(PI)).isEqualTo("homer");

    givenTombstone();
    assertThat(service.assistedByOf(PI)).isNull();

    givenRecord("bart");
    assertThat(service.assistedByOf(PI)).isNull();
  }

  @Test
  void starterOfAnEndedCaseIsAllowedWithoutTheEngine() {
    authenticateAs("alice", List.of("applicant"));
    givenRecord("alice");

    assertThat(service.canAccessCase(PI)).isTrue();
    verifyNoInteractions(engine);
  }

  @Test
  void nonStarterIsDeniedWithoutAskingTheEngine() {
    authenticateAs("alice", List.of("applicant"));
    givenRecord("bob");

    assertThat(service.canAccessCase(PI)).isFalse();
    verifyNoInteractions(engine);
  }

  @Test
  void aDeletedDraftIsDeniedToEveryoneWithoutAskingTheEngine() {
    givenTombstone();

    authenticateAs("alice", List.of("applicant"));
    assertThat(service.canAccessCase(PI)).isFalse();
    authenticateAs("homer", List.of("civil-servant"));
    assertThat(service.canAccessCase(PI)).isFalse();
    assertThat(service.starterOf(PI)).isNull();
    verifyNoInteractions(engine);
  }

  @Test
  void aJustStartedCaseIsFoundThroughTheRunningInstancesInitiator() {
    authenticateAs("alice", List.of("applicant"));
    when(records.find(PI)).thenReturn(Optional.empty());
    when(engine.getStringVariable(PI, "initiator")).thenReturn("alice");

    assertThat(service.canAccessCase(PI)).isTrue();
    assertThat(service.isCaseStarter(PI)).isTrue();
  }

  @Test
  void theRuntimeFallbackRefusesAnotherUsersCase() {
    authenticateAs("alice", List.of("applicant"));
    when(records.find(PI)).thenReturn(Optional.empty());
    when(engine.getStringVariable(PI, "initiator")).thenReturn("bob");

    assertThat(service.canAccessCase(PI)).isFalse();
    assertThat(service.isCaseStarter(PI)).isFalse();
  }

  @Test
  void anUnknownCaseIsDenied() {
    authenticateAs("alice", List.of("applicant"));
    when(records.find(PI)).thenReturn(Optional.empty());
    when(engine.getStringVariable(PI, "initiator")).thenReturn(null);

    assertThat(service.canAccessCase(PI)).isFalse();
  }

  @Test
  void civilServantMayAccessAnyRecordedCase() {
    authenticateAs("reviewer", List.of("civil-servant"));
    givenRecord("alice");

    assertThat(service.canAccessCase(PI)).isTrue();
    verifyNoInteractions(engine);
  }

  @Test
  void adminMayAccessARunningCaseWithoutARecordYet() {
    authenticateAs("root", List.of("openregistry-admin"));
    when(records.find(PI)).thenReturn(Optional.empty());
    when(engine.runningInstanceExists(PI)).thenReturn(true);

    assertThat(service.canAccessCase(PI)).isTrue();
    verify(engine, never()).getStringVariable(anyString(), anyString());
  }

  @Test
  void reviewerIsDeniedAnUnknownCase() {
    authenticateAs("reviewer", List.of("civil-servant"));
    when(records.find(PI)).thenReturn(Optional.empty());
    when(engine.runningInstanceExists(PI)).thenReturn(false);

    assertThat(service.canAccessCase(PI)).isFalse();
  }

  @Test
  void reviewerIsNotTheStarterOfAnApplicantsCase() {
    authenticateAs("homer", List.of("civil-servant"));
    givenRecord("alice");

    assertThat(service.isCaseStarter(PI)).isFalse();
  }

  @Test
  void noAuthenticationIsDenied() {
    assertThat(service.canAccessCase(PI)).isFalse();
    verifyNoInteractions(engine, records);
  }

  @Test
  void nonJwtAuthenticationIsDenied() {
    SecurityContextHolder.getContext()
        .setAuthentication(new UsernamePasswordAuthenticationToken("alice", "pw"));

    assertThat(service.canAccessCase(PI)).isFalse();
    verifyNoInteractions(engine, records);
  }

  @Test
  void blankOrMissingPreferredUsernameIsDenied() {
    authenticateAs("   ", List.of("applicant"));
    assertThat(service.canAccessCase(PI)).isFalse();
    authenticateAs(null, List.of("applicant"));
    assertThat(service.canAccessCase(PI)).isFalse();
    verifyNoInteractions(engine, records);
  }

  @Test
  void identityIsTheUsernameClaimNotTheSubject() {
    authenticateAs("alice", null);
    givenRecord("subject-uuid");

    assertThat(service.canAccessCase(PI)).isFalse();
  }

  @Test
  void completedStepAssigneesComeFromTheRecord() {
    when(records.completedUserStepAssignees(PI)).thenReturn(Set.of("homer"));

    assertThat(service.completedStepAssignees(PI)).containsExactly("homer");
    verifyNoInteractions(engine);
  }

  @Test
  void ownCaseIdsAreTheCasesTheCallerStarted() {
    authenticateAs("homer", List.of("civil-servant"));
    when(records.idsStartedBy("homer", CaseAccessService.MAX_OWN_CASES)).thenReturn(List.of(PI));

    assertThat(service.ownCaseIds()).containsExactly(PI);
  }

  @Test
  void ownCaseIdsWithoutAuthenticationAreEmpty() {
    assertThat(service.ownCaseIds()).isEmpty();
    verifyNoInteractions(records);
  }
}
