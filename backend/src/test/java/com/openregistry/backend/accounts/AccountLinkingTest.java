package com.openregistry.backend.accounts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.openregistry.backend.casehistory.CaseFixtures;
import com.openregistry.backend.casehistory.CaseHistory;
import com.openregistry.backend.casehistory.CaseHistoryIngest;
import com.openregistry.backend.casehistory.CaseHistoryRepository;
import com.openregistry.backend.engine.EngineClient;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import tools.jackson.databind.ObjectMapper;

/**
 * A person's assisted cases move to their account on the first request whose token carries their
 * verified personal code, once, and never to a second account with the same code.
 */
@SpringBootTest
@AutoConfigureMockMvc
class AccountLinkingTest {

  private static final Instant T0 = Instant.parse("2026-12-01T08:00:00Z");

  @Autowired MockMvc mvc;
  @Autowired CaseHistoryIngest ingest;
  @Autowired CaseHistoryRepository cases;
  @Autowired ObjectMapper json;
  @MockitoBean EngineClient engine;
  @MockitoBean S3Client s3Client;
  @MockitoBean S3Presigner s3Presigner;

  private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
  private final Logger logger = (Logger) LoggerFactory.getLogger(AccountLinker.class);

  private CaseFixtures fixtures;
  private String code;
  private String bart;
  private String person;

  @BeforeEach
  void setUp() {
    fixtures = new CaseFixtures(ingest, json);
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
    return fixtures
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

    CaseHistory record = cases.findById(pi).orElseThrow();
    assertThat(record.getStartedBy()).isEqualTo(person);
    assertThat(record.getAssistedBy()).isEqualTo("homer");
    assertThat(record.getApplicantCode()).isEqualTo(code);
  }

  @Test
  void anAssistedCaseMovesToBartOnHisFirstCallAndOnlyOnce() throws Exception {
    String taskId = "task-" + UUID.randomUUID();
    String pi = assistedCase(taskId);
    when(engine.openTaskIds(pi, person)).thenReturn(List.of(taskId));

    mvc.perform(get("/api/cases").with(user(bart, code)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(1))
        .andExpect(jsonPath("$.items[0].processInstanceId").value(pi));

    verify(engine).setStringVariable(pi, "initiator", bart);
    verify(engine).grantRead(bart, EngineClient.PROCESS_INSTANCE, pi);
    verify(engine).grantRead(bart, EngineClient.HISTORIC_PROCESS_INSTANCE, pi);
    verify(engine).setTaskAssignee(taskId, bart);
    assertThat(cases.findById(pi).orElseThrow().getStartedBy()).isEqualTo(bart);

    mvc.perform(get("/api/cases").with(user(bart, code))).andExpect(status().isOk());

    verify(engine).setStringVariable(pi, "initiator", bart);
    verify(engine).setTaskAssignee(taskId, bart);
  }

  @Test
  void aTokenWithoutTheClaimLinksNothing() throws Exception {
    String pi = assistedCase("task-" + UUID.randomUUID());

    mvc.perform(get("/api/cases").with(user(bart, null)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(0));

    verify(engine, never()).setStringVariable(anyString(), anyString(), anyString());
    verify(engine, never()).grantRead(anyString(), anyInt(), anyString());
    assertThat(cases.findById(pi).orElseThrow().getStartedBy()).isEqualTo(person);
  }

  @Test
  void aSecondAccountWithALinkedCodeLinksNothingAndLogsAnError() throws Exception {
    mvc.perform(get("/api/cases").with(user(bart, code))).andExpect(status().isOk());
    String later = assistedCase("task-" + UUID.randomUUID());

    mvc.perform(get("/api/cases").with(user("lisa-" + bart, code)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(0));

    assertThat(cases.findById(later).orElseThrow().getStartedBy()).isEqualTo(person);
    verify(engine, never()).grantRead(anyString(), anyInt(), anyString());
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
  void aMalformedClaimIsIgnored() throws Exception {
    assistedCase("task-" + UUID.randomUUID());

    mvc.perform(get("/api/cases").with(user(bart, code.toLowerCase(Locale.ROOT))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(0));

    verify(engine, never()).grantRead(anyString(), anyInt(), anyString());
  }
}
