package com.openregistry.backend.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.openregistry.backend.accounts.AccountLinks;
import com.openregistry.backend.casehistory.CaseHistory;
import com.openregistry.backend.casehistory.CaseHistoryReader;
import com.openregistry.backend.engine.EngineClient;
import com.openregistry.backend.security.CaseAccessService;
import com.openregistry.backend.security.RealmRoleAuthorities;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/** The case history decides who may see a case; only a case without a record asks the engine. */
class CaseAccessServiceTest {

  private static final String PI = "pi-1";

  private final CaseHistoryReader caseHistoryReader = mock(CaseHistoryReader.class);
  private final EngineClient engineClient = mock(EngineClient.class);
  private final AccountLinks accountLinks = mock(AccountLinks.class);
  private final CaseAccessService caseAccessService =
      new CaseAccessService(caseHistoryReader, engineClient, accountLinks);

  @AfterEach
  void clearSecurityContext() {
    SecurityContextHolder.clearContext();
  }

  private static void authenticateAs(String preferredUsername, List<String> realmRoles) {
    authenticateAs(preferredUsername, realmRoles, null);
  }

  private static void authenticateAs(
      String preferredUsername, List<String> realmRoles, String personalCode) {
    Jwt.Builder jwt = Jwt.withTokenValue("t").header("alg", "none").claim("sub", "subject-uuid");
    if (preferredUsername != null) {
      jwt.claim("preferred_username", preferredUsername);
    }
    if (realmRoles != null) {
      jwt.claim("realm_access", Map.of("roles", realmRoles));
    }
    if (personalCode != null) {
      jwt.claim("personal_code", personalCode);
    }
    Jwt token = jwt.build();
    SecurityContextHolder.getContext()
        .setAuthentication(
            new JwtAuthenticationToken(token, new RealmRoleAuthorities().convert(token)));
  }

  private void givenRecord(String starter) {
    CaseHistory record = mock(CaseHistory.class);
    when(record.getStartedBy()).thenReturn(starter);
    when(caseHistoryReader.find(PI)).thenReturn(Optional.of(record));
  }

  private void givenTombstone() {
    CaseHistory record = mock(CaseHistory.class);
    when(record.isDeleted()).thenReturn(true);
    when(caseHistoryReader.find(PI)).thenReturn(Optional.of(record));
  }

  @Test
  void starterOfAnEndedCaseIsAllowedWithoutTheEngine() {
    authenticateAs("alice", List.of("applicant"));
    givenRecord("alice");

    assertThat(caseAccessService.canAccessCase(PI)).isTrue();
    verifyNoInteractions(engineClient);
  }

  @Test
  void nonStarterIsDeniedWithoutAskingTheEngine() {
    authenticateAs("alice", List.of("applicant"));
    givenRecord("bob");

    assertThat(caseAccessService.canAccessCase(PI)).isFalse();
    verifyNoInteractions(engineClient);
  }

  @Test
  void aDeletedDraftIsDeniedToEveryoneWithoutAskingTheEngine() {
    givenTombstone();

    authenticateAs("alice", List.of("applicant"));
    assertThat(caseAccessService.canAccessCase(PI)).isFalse();
    authenticateAs("homer", List.of("civil-servant"));
    assertThat(caseAccessService.canAccessCase(PI)).isFalse();
    assertThat(caseAccessService.starterOf(PI)).isNull();
    verifyNoInteractions(engineClient);
  }

  @Test
  void aJustStartedCaseIsFoundThroughTheRunningInstancesInitiator() {
    authenticateAs("alice", List.of("applicant"));
    when(caseHistoryReader.find(PI)).thenReturn(Optional.empty());
    when(engineClient.getStringVariable(PI, "initiator")).thenReturn("alice");

    assertThat(caseAccessService.canAccessCase(PI)).isTrue();
    assertThat(caseAccessService.isCaseStarter(PI)).isTrue();
  }

  @Test
  void theRuntimeFallbackRefusesAnotherUsersCase() {
    authenticateAs("alice", List.of("applicant"));
    when(caseHistoryReader.find(PI)).thenReturn(Optional.empty());
    when(engineClient.getStringVariable(PI, "initiator")).thenReturn("bob");

    assertThat(caseAccessService.canAccessCase(PI)).isFalse();
    assertThat(caseAccessService.isCaseStarter(PI)).isFalse();
  }

  @Test
  void anUnknownCaseIsDenied() {
    authenticateAs("alice", List.of("applicant"));
    when(caseHistoryReader.find(PI)).thenReturn(Optional.empty());
    when(engineClient.getStringVariable(PI, "initiator")).thenReturn(null);

    assertThat(caseAccessService.canAccessCase(PI)).isFalse();
  }

  @Test
  void civilServantMayAccessAnyRecordedCase() {
    authenticateAs("reviewer", List.of("civil-servant"));
    givenRecord("alice");

    assertThat(caseAccessService.canAccessCase(PI)).isTrue();
    verifyNoInteractions(engineClient);
  }

  @Test
  void adminMayAccessARunningCaseWithoutARecordYet() {
    authenticateAs("root", List.of("openregistry-admin"));
    when(caseHistoryReader.find(PI)).thenReturn(Optional.empty());
    when(engineClient.runningInstanceExists(PI)).thenReturn(true);

    assertThat(caseAccessService.canAccessCase(PI)).isTrue();
    verify(engineClient, never()).getStringVariable(anyString(), anyString());
  }

  @Test
  void reviewerIsDeniedAnUnknownCase() {
    authenticateAs("reviewer", List.of("civil-servant"));
    when(caseHistoryReader.find(PI)).thenReturn(Optional.empty());
    when(engineClient.runningInstanceExists(PI)).thenReturn(false);

    assertThat(caseAccessService.canAccessCase(PI)).isFalse();
  }

  @Test
  void reviewerIsNotTheStarterOfAnApplicantsCase() {
    authenticateAs("homer", List.of("civil-servant"));
    givenRecord("alice");

    assertThat(caseAccessService.isCaseStarter(PI)).isFalse();
  }

  @Test
  void theLinkedAccountIsTheApplicantOfAnUnmovedAssistedCaseButGetsNoStarterRights() {
    authenticateAs("homer", List.of("civil-servant"));
    givenAssistedRecord("person:p-1", "39001010001");
    when(accountLinks.usernameOf("39001010001")).thenReturn(Optional.of("homer"));

    assertThat(caseAccessService.isApplicant(PI)).isTrue();
    assertThat(caseAccessService.isCaseStarter(PI)).isFalse();
  }

  @Test
  void aSecondAccountWithTheApplicantsPersonalCodeIsTheApplicantToo() {
    authenticateAs("homer-2", List.of("civil-servant"), "39001010001");
    givenAssistedRecord("homer", "39001010001");
    when(accountLinks.usernameOf("39001010001")).thenReturn(Optional.of("homer"));

    assertThat(caseAccessService.isApplicant(PI)).isTrue();
  }

  @Test
  void anAssistedCaseWithoutARecordYetIsCheckedWithTheEngine() {
    authenticateAs("homer", List.of("civil-servant"));
    when(caseHistoryReader.find(PI)).thenReturn(Optional.empty());
    when(engineClient.getStringVariable(PI, "initiator")).thenReturn("person:p-1");
    when(engineClient.getStringVariable(PI, "applicantCode")).thenReturn("39001010001");
    when(accountLinks.usernameOf("39001010001")).thenReturn(Optional.of("homer"));

    assertThat(caseAccessService.isApplicant(PI)).isTrue();
  }

  @Test
  void anotherCivilServantIsNotTheApplicantOfAnAssistedCase() {
    authenticateAs("marge", List.of("civil-servant"), "49001010002");
    givenAssistedRecord("person:p-1", "39001010001");
    when(accountLinks.usernameOf("39001010001")).thenReturn(Optional.of("homer"));

    assertThat(caseAccessService.isApplicant(PI)).isFalse();
  }

  private void givenAssistedRecord(String owner, String code) {
    CaseHistory record = mock(CaseHistory.class);
    when(record.getStartedBy()).thenReturn(owner);
    when(record.getApplicantCode()).thenReturn(code);
    when(caseHistoryReader.find(PI)).thenReturn(Optional.of(record));
  }

  @Test
  void noAuthenticationIsDenied() {
    assertThat(caseAccessService.canAccessCase(PI)).isFalse();
    verifyNoInteractions(engineClient, caseHistoryReader);
  }

  @Test
  void nonJwtAuthenticationIsDenied() {
    SecurityContextHolder.getContext()
        .setAuthentication(new UsernamePasswordAuthenticationToken("alice", "pw"));

    assertThat(caseAccessService.canAccessCase(PI)).isFalse();
    verifyNoInteractions(engineClient, caseHistoryReader);
  }

  @Test
  void blankOrMissingPreferredUsernameIsDenied() {
    authenticateAs("   ", List.of("applicant"));
    assertThat(caseAccessService.canAccessCase(PI)).isFalse();
    authenticateAs(null, List.of("applicant"));
    assertThat(caseAccessService.canAccessCase(PI)).isFalse();
    verifyNoInteractions(engineClient, caseHistoryReader);
  }

  @Test
  void identityIsTheUsernameClaimNotTheSubject() {
    authenticateAs("alice", null);
    givenRecord("subject-uuid");

    assertThat(caseAccessService.canAccessCase(PI)).isFalse();
  }

  @Test
  void ownCaseIdsAreTheCasesTheCallerStarted() {
    authenticateAs("homer", List.of("civil-servant"));
    when(caseHistoryReader.idsStartedBy("homer", CaseAccessService.MAX_OWN_CASES))
        .thenReturn(List.of(PI));

    assertThat(caseAccessService.ownCaseIds()).containsExactly(PI);
  }

  @Test
  void ownCaseIdsWithoutAuthenticationAreEmpty() {
    assertThat(caseAccessService.ownCaseIds()).isEmpty();
    verifyNoInteractions(caseHistoryReader);
  }
}
