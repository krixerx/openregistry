package com.openregistry.backend.accounts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.openregistry.backend.casehistory.AfterCommitWorker;
import com.openregistry.backend.casehistory.CaseFixtures;
import com.openregistry.backend.casehistory.CaseHistory;
import com.openregistry.backend.casehistory.CaseHistoryIngest;
import com.openregistry.backend.casehistory.CaseHistoryRepository;
import com.openregistry.backend.casehistory.WorkerGate;
import com.openregistry.backend.engine.EngineClient;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.ObjectMapper;

/**
 * A person's assisted cases move to their account at the first sign-in with their personal code,
 * once, and never to a second account.
 */
@SpringBootTest
@AutoConfigureMockMvc
class AccountLinkingTest {

  private static final Instant T0 = Instant.parse("2026-12-01T08:00:00Z");

  @Autowired MockMvc mockMvc;
  @Autowired CaseHistoryIngest caseHistoryIngest;
  @Autowired CaseHistoryRepository caseHistoryRepository;
  @Autowired ObjectMapper objectMapper;
  @Autowired AccountLinker accountLinker;
  @Autowired JdbcTemplate jdbcTemplate;
  @Autowired AfterCommitWorker afterCommitWorker;
  @MockitoBean EngineClient engineClient;

  private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
  private final Logger logger = (Logger) LoggerFactory.getLogger(AccountLinker.class);

  private CaseFixtures caseFixtures;
  private String code;
  private String bart;
  private String person;

  @BeforeEach
  void setUp() {
    caseFixtures = new CaseFixtures(caseHistoryIngest, objectMapper);
    String run = UUID.randomUUID().toString().replace("-", "");
    code = ("A" + run.substring(0, 10)).toUpperCase(Locale.ROOT);
    bart = "bart-" + run;
    person = "person:" + UUID.randomUUID();
    logs.start();
    logger.addAppender(logs);
  }

  @AfterEach
  void tearDown() {
    logger.detachAppender(logs);
  }

  private String assistedCase(String stepId) {
    String pi = recordAssistedCase(stepId);
    WorkerGate.awaitIdle(afterCommitWorker);
    return pi;
  }

  private String recordAssistedCase(String stepId) {
    return caseFixtures
        .start("pi-" + UUID.randomUUID(), "vehicleRegistration", "service-account", T0)
        .data("onBehalfOf", "\"" + person + "\"")
        .data("assistedBy", "\"homer\"")
        .data("applicantCode", "\"" + code + "\"")
        .openUser(stepId, "Task_SubmitDetails", "owner-vehicle", null, person)
        .apply();
  }

  private static RequestPostProcessor user(String name, String personalCode) {
    return jwt()
        .jwt(
            j -> {
              j.claim("preferred_username", name);
              if (personalCode != null) {
                j.claim("personal_code", personalCode);
              }
            });
  }

  @Test
  void theIngestTakesTheOwnerOperatorAndCodeFromAnAssistedStart() {
    String pi = assistedCase("task-" + UUID.randomUUID());

    CaseHistory record = caseHistoryRepository.findById(pi).orElseThrow();
    assertThat(record.getStartedBy()).isEqualTo(person);
    assertThat(record.getAssistedBy()).isEqualTo("homer");
    assertThat(record.getApplicantCode()).isEqualTo(code);
  }

  @Test
  void anAssistedCaseMovesToBartOnHisFirstCallAndOnlyOnce() throws Exception {
    String taskId = "task-" + UUID.randomUUID();
    String pi = assistedCase(taskId);
    when(engineClient.openTaskIds(pi, person)).thenReturn(List.of(taskId));

    mockMvc
        .perform(get("/api/cases").with(user(bart, code)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(1))
        .andExpect(jsonPath("$.items[0].processInstanceId").value(pi));

    verify(engineClient).setStringVariable(pi, "initiator", bart);
    verify(engineClient).grantRead(bart, EngineClient.PROCESS_INSTANCE, pi);
    verify(engineClient).grantRead(bart, EngineClient.HISTORIC_PROCESS_INSTANCE, pi);
    verify(engineClient).setTaskAssignee(taskId, bart);
    assertThat(caseHistoryRepository.findById(pi).orElseThrow().getStartedBy()).isEqualTo(bart);

    mockMvc.perform(get("/api/cases").with(user(bart, code))).andExpect(status().isOk());

    verify(engineClient).setStringVariable(pi, "initiator", bart);
    verify(engineClient).setTaskAssignee(taskId, bart);
  }

  @Test
  void aTokenWithoutTheClaimLinksNothing() throws Exception {
    String pi = assistedCase("task-" + UUID.randomUUID());

    mockMvc
        .perform(get("/api/cases").with(user(bart, null)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(0));

    verify(engineClient, never()).setStringVariable(anyString(), anyString(), anyString());
    verify(engineClient, never()).grantRead(anyString(), anyInt(), anyString());
    assertThat(caseHistoryRepository.findById(pi).orElseThrow().getStartedBy()).isEqualTo(person);
  }

  @Test
  void aSecondAccountWithALinkedCodeLinksNothingAndLogsAnError() throws Exception {
    mockMvc.perform(get("/api/cases").with(user(bart, code))).andExpect(status().isOk());
    String later = assistedCase("task-" + UUID.randomUUID());

    mockMvc
        .perform(get("/api/cases").with(user("lisa-" + bart, code)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(0));

    assertThat(caseHistoryRepository.findById(later).orElseThrow().getStartedBy()).isEqualTo(bart);
    verify(engineClient, never()).grantRead(eq("lisa-" + bart), anyInt(), anyString());
    verify(engineClient, never()).setStringVariable(anyString(), anyString(), eq("lisa-" + bart));
    assertThat(logs.list)
        .anySatisfy(
            event -> {
              assertThat(event.getLevel().toString()).isEqualTo("ERROR");
              assertThat(event.getFormattedMessage())
                  .contains("lisa-" + bart)
                  .contains(bart)
                  .doesNotContain(code);
            });
  }

  @Test
  void aCaseRecordedAfterTheMoveGoesToTheAccountAtOnce() throws Exception {
    mockMvc.perform(get("/api/cases").with(user(bart, code))).andExpect(status().isOk());

    String late = assistedCase("task-" + UUID.randomUUID());

    assertThat(caseHistoryRepository.findById(late).orElseThrow().getStartedBy()).isEqualTo(bart);
    verify(engineClient).setStringVariable(late, "initiator", bart);
    mockMvc
        .perform(get("/api/cases").with(user(bart, code)))
        .andExpect(jsonPath("$.items[0].processInstanceId").value(late));
  }

  @Test
  void aCaseWhoseCodeArrivesInALaterBatchIsStillMoved() throws Exception {
    mockMvc.perform(get("/api/cases").with(user(bart, code))).andExpect(status().isOk());
    CaseFixtures.Case late =
        caseFixtures
            .start("pi-" + UUID.randomUUID(), "vehicleRegistration", "service-account", T0)
            .data("onBehalfOf", "\"" + person + "\"")
            .data("assistedBy", "\"homer\"");
    String pi = late.apply();
    assertThat(caseHistoryRepository.findById(pi).orElseThrow().getStartedBy()).isEqualTo(person);

    late.data("applicantCode", "\"" + code + "\"").apply();
    WorkerGate.awaitIdle(afterCommitWorker);

    assertThat(caseHistoryRepository.findById(pi).orElseThrow().getStartedBy()).isEqualTo(bart);
  }

  @Test
  void aFailedMoveOfANewlyRecordedCaseIsDoneOnTheNextRequest() throws Exception {
    mockMvc.perform(get("/api/cases").with(user(bart, code))).andExpect(status().isOk());
    doThrow(new IllegalStateException("engine down"))
        .doNothing()
        .when(engineClient)
        .setStringVariable(anyString(), eq("initiator"), eq(bart));

    String late = assistedCase("task-" + UUID.randomUUID());
    assertThat(caseHistoryRepository.findById(late).orElseThrow().getStartedBy()).isEqualTo(person);

    mockMvc.perform(get("/api/cases").with(user(bart, code))).andExpect(status().isOk());
    assertThat(caseHistoryRepository.findById(late).orElseThrow().getStartedBy()).isEqualTo(bart);
  }

  @Test
  void aCaseWhoseMoveAfterTheCommitIsLostGoesToTheAccountOnTheNextRequest() throws Exception {
    mockMvc.perform(get("/api/cases").with(user(bart, code))).andExpect(status().isOk());

    try (WorkerGate workerGate = WorkerGate.hold(afterCommitWorker)) {
      String late = recordAssistedCase("task-" + UUID.randomUUID());
      assertThat(caseHistoryRepository.findById(late).orElseThrow().getStartedBy())
          .isEqualTo(person);
      verify(engineClient, never()).setStringVariable(late, "initiator", bart);

      mockMvc
          .perform(get("/api/cases").with(user(bart, code)))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.items[0].processInstanceId").value(late));
      verify(engineClient).setStringVariable(late, "initiator", bart);
    }
  }

  @Test
  void aRunThatFailsHalfwayIsFinishedByALaterRequest() throws Exception {
    String first = assistedCase("task-" + UUID.randomUUID());
    String second = assistedCase("task-" + UUID.randomUUID());
    doNothing()
        .doThrow(new IllegalStateException("engine down"))
        .doNothing()
        .when(engineClient)
        .setStringVariable(anyString(), eq("initiator"), eq(bart));

    mockMvc.perform(get("/api/cases").with(user(bart, code))).andExpect(status().isOk());
    assertThat(
            List.of(
                caseHistoryRepository.findById(first).orElseThrow().getStartedBy(),
                caseHistoryRepository.findById(second).orElseThrow().getStartedBy()))
        .containsExactlyInAnyOrder(bart, person);

    mockMvc.perform(get("/api/cases").with(user(bart, code))).andExpect(status().isOk());
    verify(engineClient, times(2)).setStringVariable(anyString(), eq("initiator"), eq(bart));
    jdbcTemplate.update(
        "update account_link set linking_started_at = ? where personal_code = ?",
        Timestamp.from(Instant.now().minus(Duration.ofMinutes(10))),
        code);

    mockMvc.perform(get("/api/cases").with(user(bart, code))).andExpect(status().isOk());
    assertThat(caseHistoryRepository.findById(first).orElseThrow().getStartedBy()).isEqualTo(bart);
    assertThat(caseHistoryRepository.findById(second).orElseThrow().getStartedBy()).isEqualTo(bart);
    verify(engineClient, times(3)).setStringVariable(anyString(), eq("initiator"), eq(bart));
  }

  @Test
  void aMoveThatFailedAfterTheOwnerChangedIsFinishedWithoutChangingItAgain() throws Exception {
    mockMvc.perform(get("/api/cases").with(user(bart, code))).andExpect(status().isOk());
    doThrow(new IllegalStateException("engine down"))
        .doNothing()
        .when(engineClient)
        .grantRead(eq(bart), eq(EngineClient.PROCESS_INSTANCE), anyString());
    doAnswer(
            set -> {
              when(engineClient.getStringVariable(set.getArgument(0), "initiator"))
                  .thenReturn(bart);
              return null;
            })
        .when(engineClient)
        .setStringVariable(anyString(), eq("initiator"), eq(bart));

    String late = assistedCase("task-" + UUID.randomUUID());
    assertThat(caseHistoryRepository.findById(late).orElseThrow().getStartedBy()).isEqualTo(person);

    mockMvc.perform(get("/api/cases").with(user(bart, code))).andExpect(status().isOk());
    assertThat(caseHistoryRepository.findById(late).orElseThrow().getStartedBy()).isEqualTo(bart);
    verify(engineClient, times(1)).setStringVariable(late, "initiator", bart);
  }

  @Test
  void twoFirstRequestsAtOnceMoveTheCaseOnce() throws Exception {
    String pi = assistedCase("task-" + UUID.randomUUID());
    CountDownLatch inMove = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    doAnswer(
            invocation -> {
              inMove.countDown();
              release.await(5, TimeUnit.SECONDS);
              return null;
            })
        .when(engineClient)
        .setStringVariable(pi, "initiator", bart);

    Thread first = new Thread(() -> accountLinker.signedIn(code, bart));
    first.start();
    assertThat(inMove.await(5, TimeUnit.SECONDS)).isTrue();
    accountLinker.signedIn(code, bart);
    release.countDown();
    first.join(5_000);

    verify(engineClient, times(1)).setStringVariable(pi, "initiator", bart);
    assertThat(caseHistoryRepository.findById(pi).orElseThrow().getStartedBy()).isEqualTo(bart);
  }

  @Test
  void aMalformedClaimIsIgnored() throws Exception {
    assistedCase("task-" + UUID.randomUUID());

    mockMvc
        .perform(get("/api/cases").with(user(bart, code.toLowerCase(Locale.ROOT))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(0));

    verify(engineClient, never()).grantRead(anyString(), anyInt(), anyString());
  }
}
