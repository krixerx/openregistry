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
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import tools.jackson.databind.ObjectMapper;

/**
 * Which stored changes are told to whom. Changes are looked up one after another, so once a later
 * change has been told, an earlier one that was not told never will be.
 */
@SpringBootTest
class CaseChangeListenerTest {

  private static final Instant T0 = Instant.parse("2026-12-01T08:00:00Z");

  @Autowired CaseHistoryIngest ingest;
  @Autowired CaseHistoryRepository cases;
  @Autowired CaseDrafts drafts;
  @Autowired AccountLinker linker;
  @Autowired ObjectMapper json;
  @Autowired TransactionTemplate transactions;
  @Autowired ApplicationEventPublisher publisher;
  @MockitoBean ChangeStreams streams;
  @MockitoBean EngineClient engine;
  @MockitoBean S3Client s3Client;
  @MockitoBean S3Presigner s3Presigner;

  private final String bart = "bart-" + UUID.randomUUID();
  private final String pi = "pi-" + UUID.randomUUID();
  private CaseFixtures fixtures;

  @BeforeEach
  void aStreamIsOpen() {
    fixtures = new CaseFixtures(ingest, json);
    when(streams.openCount()).thenReturn(1);
  }

  @Test
  void anAppliedBatchIsToldToTheCasesApplicantOnly() {
    fixtures.start(pi, "svc", bart, T0).apply();

    verify(streams, timeout(5_000)).changed(bart, pi);
    verify(streams, never()).changed(argThat(user -> !bart.equals(user)), eq(pi));
  }

  @Test
  void aBatchThatRollsBackTellsNothing() {
    transactions.executeWithoutResult(
        status -> {
          fixtures.start(pi, "svc", bart, T0).apply();
          status.setRollbackOnly();
        });

    assertThat(cases.findById(pi)).isEmpty();
    assertNothingToldAbout(pi);
  }

  @Test
  void aBatchOfDuplicatesTellsNothing() {
    CaseFixtures.Case bartsCase = fixtures.start(pi, "svc", bart, T0);
    bartsCase.apply();
    verify(streams, timeout(5_000)).changed(bart, pi);
    clearInvocations(streams);

    bartsCase.apply();

    assertNothingToldAbout(pi);
  }

  @Test
  void aDeletedDraftTellsNothing() {
    CaseFixtures.Case draft = fixtures.start(pi, "svc", bart, T0);
    draft.apply();
    verify(streams, timeout(5_000)).changed(bart, pi);
    assertThat(drafts.delete(pi, bart, () -> {})).isEqualTo(CaseDrafts.Outcome.DELETED);
    clearInvocations(streams);

    draft.end("cancelled", null).apply();
    publisher.publishEvent(new CaseChanged(pi));

    assertNothingToldAbout(pi);
  }

  @Test
  void anAssistedCaseIsToldToTheAccountItMovesTo() {
    String code = personalCode();
    linker.signedIn(code, bart);

    fixtures
        .start(pi, "svc", "service-account", T0)
        .data("onBehalfOf", "\"person:" + UUID.randomUUID() + "\"")
        .data("assistedBy", "\"homer\"")
        .data("applicantCode", "\"" + code + "\"")
        .apply();

    verify(streams, timeout(5_000).atLeastOnce()).changed(bart, pi);
  }

  @Test
  void theFirstSignInTellsOfTheCasesItBrings() {
    String code = personalCode();
    fixtures
        .start(pi, "svc", "service-account", T0)
        .data("onBehalfOf", "\"person:" + UUID.randomUUID() + "\"")
        .data("assistedBy", "\"homer\"")
        .data("applicantCode", "\"" + code + "\"")
        .apply();

    linker.signedIn(code, bart);

    verify(streams, timeout(5_000)).changed(bart, pi);
  }

  private static String personalCode() {
    String random = UUID.randomUUID().toString().replace("-", "");
    return ("A" + random.substring(0, 10)).toUpperCase(Locale.ROOT);
  }

  private void assertNothingToldAbout(String silent) {
    String later = "pi-" + UUID.randomUUID();
    fixtures.start(later, "svc", bart, T0).apply();
    verify(streams, timeout(5_000)).changed(bart, later);
    verify(streams, never()).changed(any(), eq(silent));
  }
}
