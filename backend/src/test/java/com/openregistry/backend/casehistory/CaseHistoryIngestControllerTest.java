package com.openregistry.backend.casehistory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.openregistry.backend.engine.EngineClient;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** The ingest endpoint through the real security chains and the real store. */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "app.internal-task-token=" + CaseHistoryIngestControllerTest.TOKEN)
class CaseHistoryIngestControllerTest {

  static final String TOKEN = "test-internal-token";

  private static final String PATH = "/api/internal/case-history/events";

  @Autowired MockMvc mockMvc;
  @Autowired CaseHistoryRepository caseHistoryRepository;
  @Autowired CaseHistoryStepRepository caseHistoryStepRepository;
  @MockitoBean EngineClient engineClient;

  private String pi;

  @BeforeEach
  void newCase() {
    pi = "pi-" + UUID.randomUUID();
  }

  @Test
  void aValidBatchWithTheTokenIsApplied() throws Exception {
    send(TOKEN, batch(started(1) + "," + data(2)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.accepted").value(2))
        .andExpect(jsonPath("$.lastSeq").value(2));

    CaseHistory record = caseHistoryRepository.findById(pi).orElseThrow();
    assertThat(record.getStartedBy()).isEqualTo("bart");
    assertThat(record.getCaseNumber()).isEqualTo("VR-2026-000123");
  }

  @Test
  void theContractExampleIsAppliedInFull() throws Exception {
    String step = pi + "/task-1";
    String wait = pi + "/act-1";
    send(
            TOKEN,
            batch(
                started(1)
                    + ","
                    + data(2)
                    + ","
                    + """
                      {"eventId":"e3","seq":3,"occurredAt":"2026-12-05T10:16:00Z",
                      "type":"step-opened","stepId":"%1$s","kind":"user",
                      "taskKey":"Task_SubmitDetails","name":"Submit owner & vehicle details",
                      "formRef":"owner-vehicle","candidateGroup":null,"assignee":"bart"},
                      {"eventId":"e4","seq":4,"occurredAt":"2026-12-05T10:17:00Z",
                      "type":"step-assigned","stepId":"%1$s","assignee":"homer"},
                      {"eventId":"e5","seq":5,"occurredAt":"2026-12-05T10:18:00Z",
                      "type":"step-completed","stepId":"%1$s","assignee":"homer",
                      "completedBy":"marge","outcome":"sendback"},
                      {"eventId":"e6","seq":6,"occurredAt":"2026-12-05T10:19:00Z",
                      "type":"step-opened","stepId":"%2$s","kind":"wait",
                      "taskKey":"Receive_Payment","name":"Wait for payment",
                      "formRef":null,"candidateGroup":null,"assignee":null},
                      {"eventId":"e7","seq":7,"occurredAt":"2026-12-05T10:20:00Z",
                      "type":"step-cancelled","stepId":"%2$s"},
                      {"eventId":"e8","seq":8,"occurredAt":"2026-12-05T10:20:01Z",
                      "type":"data-changed","name":"owner",
                      "value":{"firstName":"Bart","children":[1,2]}},
                      {"eventId":"e9","seq":9,"occurredAt":"2026-12-05T10:20:02Z",
                      "type":"data-changed","name":"sendBackReason","value":null},
                      {"eventId":"e10","seq":10,"occurredAt":"2026-12-05T10:21:00Z",
                      "type":"case-ended","status":"completed",
                      "endActivityId":"EndEvent_Registered","reason":null}"""
                        .formatted(step, wait)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.accepted").value(10))
        .andExpect(jsonPath("$.lastSeq").value(10));

    CaseHistory record = caseHistoryRepository.findById(pi).orElseThrow();
    assertThat(record.getStatus()).isEqualTo(CaseHistory.COMPLETED);
    assertThat(record.getOutcome()).isEqualTo("EndEvent_Registered");
    assertThat(record.getEndedAt()).isEqualTo(Instant.parse("2026-12-05T10:21:00Z"));
    assertThat(record.getData())
        .isEqualTo(
            "{\"caseNumber\":\"VR-2026-000123\","
                + "\"owner\":{\"firstName\":\"Bart\",\"children\":[1,2]},"
                + "\"sendBackReason\":null}");
    List<CaseHistoryStep> list =
        caseHistoryStepRepository.findByProcessInstanceIdOrderByPosition(pi);
    assertThat(list).extracting(CaseHistoryStep::getStepId).containsExactly(step, wait);
    CaseHistoryStep submit = list.get(0);
    assertThat(submit.getKind()).isEqualTo("user");
    assertThat(submit.getName()).isEqualTo("Submit owner & vehicle details");
    assertThat(submit.getFormRef()).isEqualTo("owner-vehicle");
    assertThat(submit.getStatus()).isEqualTo(CaseHistoryStep.COMPLETED);
    assertThat(submit.getAssignee()).isEqualTo("homer");
    assertThat(submit.getAssignedAt()).isEqualTo(Instant.parse("2026-12-05T10:17:00Z"));
    assertThat(submit.getOutcome()).isEqualTo("sendback");
    assertThat(submit.getCompletedBy()).isEqualTo("marge");
    CaseHistoryStep payment = list.get(1);
    assertThat(payment.getKind()).isEqualTo("wait");
    assertThat(payment.getFormRef()).isNull();
    assertThat(payment.getStatus()).isEqualTo(CaseHistoryStep.CANCELLED);
  }

  @Test
  void aDuplicateBatchIsAcceptedAgain() throws Exception {
    send(TOKEN, batch(started(1))).andExpect(status().isOk());

    send(TOKEN, batch(started(1)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.accepted").value(0))
        .andExpect(jsonPath("$.lastSeq").value(1));
  }

  @Test
  void withoutTheTokenIs401AndStoresNothing() throws Exception {
    mockMvc
        .perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(batch(started(1))))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("invalid_internal_token"));

    assertThat(caseHistoryRepository.findById(pi)).isEmpty();
  }

  @Test
  void withAWrongTokenIs401AndStoresNothing() throws Exception {
    send("not-" + TOKEN, batch(started(1)))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("invalid_internal_token"));

    assertThat(caseHistoryRepository.findById(pi)).isEmpty();
  }

  @Test
  void aUserJwtIs401AndStoresNothing() throws Exception {
    mockMvc
        .perform(
            post(PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .content(batch(started(1)))
                .with(jwt().jwt(j -> j.claim("preferred_username", "bart"))))
        .andExpect(status().isUnauthorized());

    assertThat(caseHistoryRepository.findById(pi)).isEmpty();
  }

  @Test
  void aGapIs409WithTheExpectedSeq() throws Exception {
    send(TOKEN, batch(started(1))).andExpect(status().isOk());

    send(TOKEN, batch(data(3)))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("sequence_gap"))
        .andExpect(jsonPath("$.expectedSeq").value(2));

    assertThat(caseHistoryRepository.findById(pi).orElseThrow().getLastSeq()).isEqualTo(1);
  }

  @Test
  void anUnknownTypeIs400AndStoresNothing() throws Exception {
    send(
            TOKEN,
            batch(
                "{\"eventId\":\"e\",\"seq\":1,\"occurredAt\":\"2026-12-05T10:00:00Z\","
                    + "\"type\":\"case-exploded\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("bad_request"))
        .andExpect(jsonPath("$.message").value("Event seq 1: unknown type."));

    assertThat(caseHistoryRepository.findById(pi)).isEmpty();
  }

  @Test
  void aCaseNamedWithoutANameIs400AndStoresNothing() throws Exception {
    send(
            TOKEN,
            batch(
                started(1)
                    + ",{\"eventId\":\"e\",\"seq\":2,\"occurredAt\":\"2026-12-05T10:00:00Z\","
                    + "\"type\":\"case-named\",\"name\":\" \"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("bad_request"))
        .andExpect(jsonPath("$.message").value("Event seq 2: name is required."));

    assertThat(caseHistoryRepository.findById(pi)).isEmpty();
  }

  @Test
  void eventsOutOfOrderAre400() throws Exception {
    send(TOKEN, batch(data(2) + "," + started(1)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Events must be in ascending seq."));
  }

  @Test
  void aMissingProcessInstanceIdIs400() throws Exception {
    send(TOKEN, "{\"events\":[" + started(1) + "]}")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("processInstanceId is required."));
  }

  private ResultActions send(String token, String body) throws Exception {
    return mockMvc.perform(
        post(PATH)
            .contentType(MediaType.APPLICATION_JSON)
            .header("X-Internal-Token", token)
            .content(body));
  }

  private String batch(String events) {
    return "{\"processInstanceId\":\"" + pi + "\",\"events\":[" + events + "]}";
  }

  private static String started(int seq) {
    return """
        {"eventId":"%s","seq":%d,"occurredAt":"2026-12-05T10:15:30.123Z","type":"case-started",\
        "serviceKey":"vehicleRegistration","processDefinitionId":"vehicleRegistration:3:abc",\
        "startedBy":"bart","businessKey":null}"""
        .formatted(UUID.randomUUID(), seq);
  }

  private static String data(int seq) {
    return """
        {"eventId":"%s","seq":%d,"occurredAt":"2026-12-05T10:15:31Z","type":"data-changed",\
        "name":"caseNumber","value":"VR-2026-000123"}"""
        .formatted(UUID.randomUUID(), seq);
  }
}
