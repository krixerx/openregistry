package com.openregistry.backend.notifications;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.openregistry.backend.casehistory.CaseFixtures;
import com.openregistry.backend.casehistory.CaseHistoryIngest;
import com.openregistry.backend.engine.EngineClient;
import com.openregistry.backend.security.Backoffice;
import com.openregistry.backend.security.RealmRoleAuthorities;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import tools.jackson.databind.ObjectMapper;

/** Reading and marking notifications through the real filter chains: only the caller's own. */
@SpringBootTest
@AutoConfigureMockMvc
class NotificationsControllerTest {

  private static final Instant T0 = Instant.parse("2026-12-01T08:00:00Z");

  @Autowired MockMvc mvc;
  @Autowired CaseHistoryIngest ingest;
  @Autowired Notifications notifications;
  @Autowired ObjectMapper json;
  @Autowired JdbcTemplate jdbc;
  @MockitoBean EngineClient engine;
  @MockitoBean S3Client s3Client;
  @MockitoBean S3Presigner s3Presigner;

  private final String run = UUID.randomUUID().toString();
  private final String bart = "bart-" + run;
  private final String lisa = "lisa-" + run;
  private final String homer = "homer-" + run;
  private final String bartsFirst = "pi-1-" + run;
  private final String bartsSecond = "pi-2-" + run;
  private final String lisasCase = "pi-3-" + run;

  @BeforeEach
  void threeCasesWithOneNotificationEach() {
    CaseFixtures fixtures = new CaseFixtures(ingest, json);
    fixtures.start(bartsFirst, "svc", bart, T0).data("caseNumber", "\"VR-1\"").apply();
    fixtures.start(bartsSecond, "svc", bart, T0).apply();
    fixtures.start(lisasCase, "svc", lisa, T0).apply();
    notifications.add(bartsFirst, Notifications.CERTIFICATE_ISSUED, "doc-secret");
    notifications.add(bartsSecond, Notifications.PAYMENT_DUE, "step");
    notifications.add(lisasCase, Notifications.SENT_BACK, "step");
    // The clock may give both of bart's the same instant, and the order is asserted.
    jdbc.update(
        "update notifications set created_at = ? where process_instance_id = ?",
        Timestamp.from(Instant.now().minusSeconds(60)),
        bartsFirst);
  }

  private static RequestPostProcessor user(String name) {
    return jwt()
        .jwt(j -> j.subject(UUID.randomUUID().toString()).claim("preferred_username", name));
  }

  private static RequestPostProcessor civilServant(String name) {
    return jwt()
        .jwt(
            j ->
                j.subject(UUID.randomUUID().toString())
                    .claim("preferred_username", name)
                    .claim("azp", Backoffice.CLIENT)
                    .claim("realm_access", Map.of("roles", List.of("civil-servant"))))
        .authorities(new RealmRoleAuthorities());
  }

  private ResultActions list(String query, RequestPostProcessor caller) throws Exception {
    return mvc.perform(get("/api/notifications" + query).with(caller)).andExpect(status().isOk());
  }

  private ResultActions markRead(Object ids, RequestPostProcessor caller) throws Exception {
    return mvc.perform(
        post("/api/notifications/read")
            .contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(Collections.singletonMap("ids", ids)))
            .with(caller));
  }

  private String idOf(String owner) throws Exception {
    return json.readTree(list("", user(owner)).andReturn().getResponse().getContentAsString())
        .at("/items/0/id")
        .asString();
  }

  @Test
  void theCallerReadsTheirOwnNewestFirst() throws Exception {
    list("", user(bart))
        .andExpect(jsonPath("$.items", hasSize(2)))
        .andExpect(jsonPath("$.items[0].processInstanceId").value(bartsSecond))
        .andExpect(jsonPath("$.items[0].caseNumber").isEmpty())
        .andExpect(jsonPath("$.items[1].id").isNotEmpty())
        .andExpect(jsonPath("$.items[1].kind").value("certificate_issued"))
        .andExpect(jsonPath("$.items[1].processInstanceId").value(bartsFirst))
        .andExpect(jsonPath("$.items[1].caseNumber").value("VR-1"))
        .andExpect(jsonPath("$.items[1].serviceKey").value("svc"))
        .andExpect(jsonPath("$.items[1].createdAt").isNotEmpty())
        .andExpect(jsonPath("$.items[1].read").value(false))
        .andExpect(jsonPath("$.items[1].sourceId").doesNotExist())
        .andExpect(jsonPath("$.total").value(2))
        .andExpect(jsonPath("$.unread").value(2))
        .andExpect(jsonPath("$.page").value(0))
        .andExpect(jsonPath("$.size").value(20));
  }

  @Test
  void withoutATokenBothAre401() throws Exception {
    mvc.perform(get("/api/notifications"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("unauthorized"));
    mvc.perform(
            post("/api/notifications/read")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"ids\":[\"" + UUID.randomUUID() + "\"]}"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("unauthorized"));
  }

  @Test
  void aTokenWithoutAUsernameIsRefused() throws Exception {
    mvc.perform(get("/api/notifications").with(jwt()))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("forbidden"));
    markRead(List.of(UUID.randomUUID()), jwt())
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("forbidden"));
  }

  @Test
  void theFiltersNarrowTheListButNotTheUnreadCount() throws Exception {
    markRead(List.of(idOf(bart)), user(bart))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.unread").value(1));

    list("?processInstanceId=" + bartsSecond, user(bart))
        .andExpect(jsonPath("$.items", hasSize(1)))
        .andExpect(jsonPath("$.items[0].read").value(true))
        .andExpect(jsonPath("$.total").value(1))
        .andExpect(jsonPath("$.unread").value(1));
    list("?unread=true", user(bart))
        .andExpect(jsonPath("$.items", hasSize(1)))
        .andExpect(jsonPath("$.items[0].processInstanceId").value(bartsFirst))
        .andExpect(jsonPath("$.total").value(1));
    list("?unread=true&processInstanceId=" + bartsSecond, user(bart))
        .andExpect(jsonPath("$.items", hasSize(0)));
  }

  @Test
  void anotherPersonsCaseIsAnEmptyList() throws Exception {
    list("?processInstanceId=" + lisasCase, user(lisa)).andExpect(jsonPath("$.total").value(1));

    list("?processInstanceId=" + lisasCase, user(bart))
        .andExpect(jsonPath("$.items", hasSize(0)))
        .andExpect(jsonPath("$.total").value(0));
  }

  @Test
  void aCivilServantGetsOnlyTheirOwnEvenThroughTheBackOffice() throws Exception {
    for (RequestPostProcessor caller :
        List.of(civilServant(homer), Backoffice.through(civilServant(homer)))) {
      list("", caller)
          .andExpect(jsonPath("$.total").value(0))
          .andExpect(jsonPath("$.unread").value(0));
      list("?processInstanceId=" + bartsFirst, caller).andExpect(jsonPath("$.total").value(0));
    }
  }

  @Test
  void aForeignAndAnUnknownIdGetTheSameAnswerAndMarkNothing() throws Exception {
    String foreign =
        markRead(List.of(idOf(lisa)), user(bart))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.unread").value(2))
            .andReturn()
            .getResponse()
            .getContentAsString();

    markRead(List.of(UUID.randomUUID()), user(bart))
        .andExpect(status().isOk())
        .andExpect(content().string(foreign));
    list("", user(lisa)).andExpect(jsonPath("$.items[0].read").value(false));
  }

  @Test
  void markingTakesOneToTwoHundredIds() throws Exception {
    List<UUID> most = Stream.generate(UUID::randomUUID).limit(200).toList();
    markRead(most, user(bart)).andExpect(status().isOk());

    List<UUID> tooMany = Stream.generate(UUID::randomUUID).limit(201).toList();
    for (Object ids :
        List.of(List.of(), tooMany, Collections.singletonList(null), List.of("not-an-id"))) {
      markRead(ids, user(bart))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("bad_request"));
    }
    markRead(null, user(bart))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("bad_request"));
  }

  @Test
  void thePagesFollowEachOther() throws Exception {
    list("?size=1&page=1", user(bart))
        .andExpect(jsonPath("$.items", hasSize(1)))
        .andExpect(jsonPath("$.items[0].processInstanceId").value(bartsFirst))
        .andExpect(jsonPath("$.total").value(2));
  }

  @ParameterizedTest
  @ValueSource(strings = {"?size=0", "?size=100000", "?page=-1", "?page=2147483647&size=200"})
  void aPageOutOfRangeIsBroughtIntoIt(String query) throws Exception {
    list(query, user(bart)).andExpect(jsonPath("$.total").value(2));
  }

  @Test
  void aCaseMovedToAnAccountBringsItsNotifications() throws Exception {
    String code = ("A" + run.replace("-", "").substring(0, 10)).toUpperCase(Locale.ROOT);
    String person = "person:" + UUID.randomUUID();
    String assisted = "pi-4-" + run;
    new CaseFixtures(ingest, json)
        .start(assisted, "svc", "service-account", T0)
        .data("onBehalfOf", "\"" + person + "\"")
        .data("assistedBy", "\"" + homer + "\"")
        .data("applicantCode", "\"" + code + "\"")
        .openWait("pay", "Task_WaitForPayment")
        .apply();
    list("", civilServant(homer)).andExpect(jsonPath("$.total").value(0));

    RequestPostProcessor marge =
        jwt().jwt(j -> j.claim("preferred_username", "marge-" + run).claim("personal_code", code));

    list("", marge)
        .andExpect(jsonPath("$.total").value(1))
        .andExpect(jsonPath("$.items[0].processInstanceId").value(assisted))
        .andExpect(jsonPath("$.items[0].kind").value("payment_due"));
  }
}
