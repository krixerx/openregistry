package com.openregistry.backend.casehistory;

import static org.assertj.core.api.Assertions.assertThat;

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
}
