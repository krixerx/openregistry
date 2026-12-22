package com.openregistry.backend.casehistory;

import static org.assertj.core.api.Assertions.assertThat;

import com.openregistry.backend.casehistory.CaseViews.CaseHistoryView;
import com.openregistry.backend.engine.EngineClient;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import tools.jackson.databind.ObjectMapper;

/** The record queries that access checks and staged uploads rely on, against the real schema. */
@SpringBootTest
class CaseHistoryReaderTest {

  private static final Instant T0 = Instant.parse("2026-11-01T08:00:00Z");

  @Autowired CaseHistoryIngest ingest;
  @Autowired CaseHistoryReader reader;
  @Autowired ObjectMapper json;
  @MockitoBean EngineClient engine;
  @MockitoBean S3Client s3Client;
  @MockitoBean S3Presigner s3Presigner;

  @Test
  void aReviewerWhoCompletedAStepIsAmongTheAssigneesWhoMayFileAnUpload() {
    String bart = "bart-" + UUID.randomUUID();
    String pi =
        new CaseFixtures(ingest, json)
            .start("pi-" + UUID.randomUUID(), "vehicleRegistration", bart, T0)
            .openUser("submit-1", "Task_Submit", "owner-vehicle", null, bart)
            .complete("submit-1", bart, null)
            .openUser("review-1", "Task_Review", "review", "civil-servant", "homer")
            .complete("review-1", "homer", "approve")
            .openUser("review-2", "Task_Review", "review", "civil-servant", "marge")
            .openWait("pay-1", "Task_WaitForPayment")
            .complete("pay-1", "carl", null)
            .apply();

    assertThat(reader.completedUserStepAssignees(pi)).containsExactlyInAnyOrder(bart, "homer");
    assertThat(reader.lastCompletedUserStep(pi).orElseThrow().getTaskKey())
        .isEqualTo("Task_Review");
  }

  @Test
  void theSubmissionAndTheReviewAreDoneWhileTheFeeIsUnpaid() {
    CaseFixtures.Case c =
        started()
            .openUser("review", "Task_Review", "review", "civil-servant", "homer")
            .complete("review", "homer", "approve")
            .openWait("pay", "Task_WaitForPayment");
    assertStepsDone(2, c);
  }

  @Test
  void aSignatureIsNotDoneWhileOneCoOwnerHasYetToSign() {
    CaseFixtures.Case c =
        started()
            .openWait("sign-1", "ReceiveTask_OwnerConfirmation")
            .openWait("sign-2", "ReceiveTask_OwnerConfirmation")
            .complete("sign-2", null, null);
    assertStepsDone(1, c);
  }

  @Test
  void aSendBackLeavesNoStepDoneOnceTheSubmissionOpensAgain() {
    CaseFixtures.Case c =
        started()
            .openUser("review", "Task_Review", "review", "civil-servant", "homer")
            .complete("review", "homer", "sendback");
    assertStepsDone(1, c);
    assertStepsDone(0, c.openUser("submit-2", "Task_Submit", "owner-vehicle", null, "bart"));
  }

  @Test
  void aRejectedSignatureIsNotDoneOnceTheSubmissionOpensAgain() {
    CaseFixtures.Case c =
        started()
            .openWait("sign-1", "ReceiveTask_OwnerConfirmation")
            .openWait("sign-2", "ReceiveTask_OwnerConfirmation")
            .complete("sign-1", null, null)
            .cancel("sign-2")
            .openUser("submit-2", "Task_Submit", "owner-vehicle", null, "bart");
    assertStepsDone(0, c);
  }

  @Test
  void theSubmissionIsDoneWhileNoStepIsOpen() {
    assertStepsDone(1, started());
  }

  /** A case of its own applicant whose submission is completed. */
  private CaseFixtures.Case started() {
    return new CaseFixtures(ingest, json)
        .start("pi-" + UUID.randomUUID(), "vehicleRegistration", "bart-" + UUID.randomUUID(), T0)
        .openUser("submit-1", "Task_Submit", "owner-vehicle", null, "bart")
        .complete("submit-1", "bart", null);
  }

  private void assertStepsDone(int expected, CaseFixtures.Case c) {
    CaseHistoryView history = reader.history(c.apply()).orElseThrow();
    assertThat(history.stepsDone()).isEqualTo(expected);
    assertThat(reader.startedBy(history.startedBy(), 0, 10).items())
        .singleElement()
        .satisfies(
            summary -> {
              assertThat(summary.stepsDone()).isEqualTo(expected);
              assertThat(summary.openStep()).isEqualTo(history.openStep());
            });
  }
}
