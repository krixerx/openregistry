package com.openregistry.backend.notifications;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.openregistry.backend.accounts.AccountLinker;
import com.openregistry.backend.casehistory.CaseChanged;
import com.openregistry.backend.casehistory.CaseDrafts;
import com.openregistry.backend.casehistory.CaseFixtures;
import com.openregistry.backend.casehistory.CaseHistoryIngest;
import com.openregistry.backend.casehistory.CaseHistoryRepository;
import com.openregistry.backend.engine.EngineClient;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * Which changes are told to whom. They are told in order, so once a later one has arrived, a
 * missing earlier one never will.
 */
@SpringBootTest
class CaseChangeListenerTest {

  private static final Instant T0 = Instant.parse("2026-12-01T08:00:00Z");

  @Autowired CaseHistoryIngest caseHistoryIngest;
  @Autowired CaseHistoryRepository caseHistoryRepository;
  @Autowired CaseDrafts caseDrafts;
  @Autowired AccountLinker accountLinker;
  @Autowired ObjectMapper objectMapper;
  @Autowired TransactionTemplate transactionTemplate;
  @Autowired ApplicationEventPublisher applicationEventPublisher;
  @MockitoBean ChangeStreams changeStreams;
  @MockitoBean EngineClient engineClient;

  private final String bart = "bart-" + UUID.randomUUID();
  private final String pi = "pi-" + UUID.randomUUID();
  private CaseFixtures caseFixtures;

  @BeforeEach
  void aStreamIsOpen() {
    caseFixtures = new CaseFixtures(caseHistoryIngest, objectMapper);
    when(changeStreams.openCount()).thenReturn(1);
  }

  @Test
  void anAppliedBatchIsToldToTheCasesApplicantOnly() {
    caseFixtures.start(pi, "svc", bart, T0).apply();

    verify(changeStreams, timeout(5_000)).changed(bart, pi);
    verify(changeStreams, never()).changed(argThat(user -> !bart.equals(user)), eq(pi));
  }

  @Test
  void aBatchThatRollsBackTellsNothing() {
    transactionTemplate.executeWithoutResult(
        status -> {
          caseFixtures.start(pi, "svc", bart, T0).apply();
          status.setRollbackOnly();
        });

    assertThat(caseHistoryRepository.findById(pi)).isEmpty();
    assertNothingToldAbout(pi);
  }

  @Test
  void aBatchOfDuplicatesTellsNothing() {
    CaseFixtures.Case bartsCase = caseFixtures.start(pi, "svc", bart, T0);
    bartsCase.apply();
    verify(changeStreams, timeout(5_000)).changed(bart, pi);
    clearInvocations(changeStreams);

    bartsCase.apply();

    assertNothingToldAbout(pi);
  }

  @Test
  void aDeletedDraftTellsNothing() {
    CaseFixtures.Case draft = caseFixtures.start(pi, "svc", bart, T0);
    draft.apply();
    verify(changeStreams, timeout(5_000)).changed(bart, pi);
    assertThat(caseDrafts.delete(pi, bart, () -> {})).isEqualTo(CaseDrafts.Outcome.DELETED);
    clearInvocations(changeStreams);

    draft.end("cancelled", null).apply();
    applicationEventPublisher.publishEvent(new CaseChanged(pi));

    assertNothingToldAbout(pi);
  }

  @Test
  void anAssistedCaseIsToldToTheAccountItMovesTo() {
    String code = personalCode();
    accountLinker.signedIn(code, bart);

    caseFixtures
        .start(pi, "svc", "service-account", T0)
        .data("onBehalfOf", "\"person:" + UUID.randomUUID() + "\"")
        .data("assistedBy", "\"homer\"")
        .data("applicantCode", "\"" + code + "\"")
        .apply();

    verify(changeStreams, timeout(5_000).atLeastOnce()).changed(bart, pi);
  }

  @Test
  void theFirstSignInTellsOfTheCasesItBrings() {
    String code = personalCode();
    caseFixtures
        .start(pi, "svc", "service-account", T0)
        .data("onBehalfOf", "\"person:" + UUID.randomUUID() + "\"")
        .data("assistedBy", "\"homer\"")
        .data("applicantCode", "\"" + code + "\"")
        .apply();

    accountLinker.signedIn(code, bart);

    verify(changeStreams, timeout(5_000)).changed(bart, pi);
  }

  private static String personalCode() {
    String random = UUID.randomUUID().toString().replace("-", "");
    return ("A" + random.substring(0, 10)).toUpperCase(Locale.ROOT);
  }

  private void assertNothingToldAbout(String silent) {
    String later = "pi-" + UUID.randomUUID();
    caseFixtures.start(later, "svc", bart, T0).apply();
    verify(changeStreams, timeout(5_000)).changed(bart, later);
    verify(changeStreams, never()).changed(any(), eq(silent));
  }
}
