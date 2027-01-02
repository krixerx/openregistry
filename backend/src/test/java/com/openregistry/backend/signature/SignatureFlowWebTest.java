package com.openregistry.backend.signature;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.openregistry.backend.casehistory.CaseLock;
import com.openregistry.backend.consent.ConsentCatalog;
import com.openregistry.backend.consent.ConsentController;
import com.openregistry.backend.documents.DocumentServiceClient;
import com.openregistry.backend.documents.DocumentServiceClient.DownloadUrl;
import com.openregistry.backend.documents.StoredDocument;
import com.openregistry.backend.engine.EngineClient;
import com.openregistry.backend.engine.EngineClient.ProcessInstanceRef;
import com.openregistry.backend.forms.RegistryClient;
import com.openregistry.backend.forms.RegistryException;
import com.openregistry.backend.links.CapabilityLinkVerifier;
import com.openregistry.backend.links.TestLinks;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The signed token alone decides the case, party and round, and no answer holds an email or token
 * of another party (docs/security.md rule 3).
 */
@WebMvcTest(controllers = ConsentController.class)
@AutoConfigureMockMvc(addFilters = false)
@Import({CapabilityLinkVerifier.class, ConsentCatalog.class})
@TestPropertySource(properties = "app.links.secret=" + TestLinks.SECRET)
class SignatureFlowWebTest {

  private static final String PI = "pi-42";
  private static final String OTHER_PI = "pi-43";
  private static final long ROUND = 5L;
  private static final String NOT_FOUND_BODY = "unknown_token";

  private static final String ARTICLES = "founder-articles-of-association";

  @Autowired MockMvc mockMvc;
  @MockitoBean EngineClient engineClient;
  @MockitoBean DocumentServiceClient documentServiceClient;
  @MockitoBean RegistryClient registryClient;
  @MockitoBean CaseLock caseLock;

  @BeforeEach
  void runLockedWork() {
    when(caseLock.hold(anyString(), any())).thenAnswer(i -> i.<Supplier<?>>getArgument(1).get());
  }

  final ObjectMapper objectMapper = new ObjectMapper();

  ObjectNode approved() {
    ObjectNode e = objectMapper.createObjectNode();
    e.put("status", "approved");
    e.put("signedAt", "2026-06-12T10:00:00Z");
    return e;
  }

  ArrayNode parties(String... nameEmail) {
    ArrayNode list = objectMapper.createArrayNode();
    for (int i = 0; i < nameEmail.length; i += 2) {
      ObjectNode p = list.addObject();
      p.put("partyId", "p" + (i / 2 + 1));
      p.put("name", nameEmail[i]);
      p.put("email", nameEmail[i + 1]);
    }
    return list;
  }

  @Nested
  class OwnerFlow {

    static final String BASE = "/api/public/consent/owner";

    void stubCase(JsonNode confirmations, Boolean rejected, Boolean sent) {
      when(engineClient.findActiveById(PI))
          .thenReturn(new ProcessInstanceRef(PI, "vehicleRegistration"));
      when(engineClient.getRawVariable(PI, "consentRound")).thenReturn(ROUND);
      // The names are in the case record.
      ArrayNode ids = objectMapper.createArrayNode();
      ids.addObject().put("partyId", "p1");
      ids.addObject().put("partyId", "p2");
      when(engineClient.getJsonVariable(PI, "additionalOwners")).thenReturn(ids);
      ObjectNode record = objectMapper.createObjectNode();
      record.put("caseId", PI);
      record.put("firstName", "Ants");
      record.put("lastName", "Avaldaja");
      record.set(
          "additionalOwners",
          parties("Olga Omanik", "olga@example.com", "Peeter", "peeter@example.com"));
      when(registryClient.get("vehicle-applications", PI)).thenReturn(Optional.of(record));
      when(engineClient.getJsonVariable(PI, "ownerConfirmations")).thenReturn(confirmations);
      when(engineClient.getBooleanVariable(PI, "rejectedByOwner")).thenReturn(rejected);
      when(engineClient.getBooleanVariable(PI, "sentToProcess")).thenReturn(sent);
    }

    ObjectNode applicantOnly() {
      ObjectNode c = objectMapper.createObjectNode();
      c.set("applicant", approved());
      return c;
    }

    String token(String partyId) {
      return TestLinks.mint(PI, partyId, "owner", ROUND);
    }

    @Test
    void statusShowsNamesAndStatesButNoEmailsOrTokens() throws Exception {
      stubCase(applicantOnly(), null, null);
      String token = token("p1");

      String body =
          mockMvc
              .perform(get(BASE + "/{token}/status", token))
              .andExpect(status().isOk())
              .andExpect(jsonPath("$.applicantName").value("Ants Avaldaja"))
              .andExpect(jsonPath("$.state").value("pending"))
              .andExpect(jsonPath("$.current.partyId").value("p1"))
              .andExpect(jsonPath("$.current.name").value("Olga Omanik"))
              .andExpect(jsonPath("$.current.isApplicant").value(false))
              .andExpect(jsonPath("$.parties.length()").value(3))
              .andExpect(jsonPath("$.parties[0].status").value("approved"))
              .andExpect(jsonPath("$.parties[2].name").value("Peeter"))
              .andReturn()
              .getResponse()
              .getContentAsString();

      assertThat(body)
          .doesNotContain("@example.com")
          .doesNotContain("\"email\"")
          .doesNotContain("\"token\"")
          .doesNotContain(token.split("[.]")[1]);
    }

    @Test
    void forgedTokenIs404() throws Exception {
      stubCase(applicantOnly(), null, null);
      String forged = TestLinks.mint("not-the-secret", PI, "p1", "owner", ROUND, far());

      mockMvc
          .perform(get(BASE + "/{token}/status", forged))
          .andExpect(status().isNotFound())
          .andExpect(jsonPath("$.code").value(NOT_FOUND_BODY))
          .andExpect(
              jsonPath("$.message").value("This confirmation link is unknown or has expired."));
    }

    @Test
    void tamperedPartyIs404() throws Exception {
      stubCase(applicantOnly(), null, null);
      String real = token("p1");
      String forged = token("p2").split("[.]")[0] + "." + real.split("[.]")[1];

      mockMvc
          .perform(get(BASE + "/{token}/status", forged))
          .andExpect(status().isNotFound())
          .andExpect(jsonPath("$.code").value(NOT_FOUND_BODY));
    }

    @Test
    void expiredTokenIs404() throws Exception {
      stubCase(applicantOnly(), null, null);
      String expired =
          TestLinks.mint(
              TestLinks.SECRET, PI, "p1", "owner", ROUND, Instant.now().getEpochSecond() - 1);

      mockMvc
          .perform(get(BASE + "/{token}/status", expired))
          .andExpect(status().isNotFound())
          .andExpect(jsonPath("$.code").value(NOT_FOUND_BODY));
    }

    @Test
    void earlierRoundIs404AndCannotSign() throws Exception {
      stubCase(applicantOnly(), null, null);
      String old = TestLinks.mint(PI, "p1", "owner", ROUND - 1);

      mockMvc.perform(get(BASE + "/{token}/status", old)).andExpect(status().isNotFound());
      mockMvc
          .perform(
              post(BASE + "/{token}", old)
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"decision\":\"approve\"}"))
          .andExpect(status().isNotFound());
      verify(engineClient, never()).correlateMessage(anyString(), anyString(), anyMap(), anyMap());
    }

    @Test
    void founderTokenDoesNotOpenOwnerEndpoints() throws Exception {
      stubCase(applicantOnly(), null, null);

      mockMvc
          .perform(get(BASE + "/{token}/status", TestLinks.mint(PI, "p1", "founder", ROUND)))
          .andExpect(status().isNotFound());
    }

    @Test
    void partyNotOnTheCaseIs404() throws Exception {
      stubCase(applicantOnly(), null, null);

      mockMvc.perform(get(BASE + "/{token}/status", token("p9"))).andExpect(status().isNotFound());
    }

    @Test
    void tokenForOneCaseCannotActOnAnother() throws Exception {
      stubCase(applicantOnly(), null, null);
      // The other case waits too, but only the token names a case.
      when(engineClient.findActiveById(OTHER_PI))
          .thenReturn(new ProcessInstanceRef(OTHER_PI, "vehicleRegistration"));
      when(engineClient.getRawVariable(OTHER_PI, "consentRound")).thenReturn(ROUND);
      when(engineClient.correlateMessage(anyString(), anyString(), anyMap(), anyMap()))
          .thenReturn(true);

      mockMvc
          .perform(
              post(BASE + "/{token}", token("p1"))
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(
                      "{\"decision\":\"approve\",\"processInstanceId\":\""
                          + OTHER_PI
                          + "\",\"partyId\":\"p2\"}"))
          .andExpect(status().isOk());

      verify(engineClient)
          .correlateMessage(eq("OwnerConfirmation"), eq(PI), eq(Map.of("partyId", "p1")), any());
      verify(engineClient, never()).correlateMessage(anyString(), eq(OTHER_PI), anyMap(), anyMap());
    }

    @Test
    void approveRecordsTheTokenPartyAndCorrelatesOnPartyId() throws Exception {
      stubCase(applicantOnly(), null, null);
      when(engineClient.correlateMessage(anyString(), anyString(), anyMap(), anyMap()))
          .thenReturn(true);

      mockMvc
          .perform(
              post(BASE + "/{token}", token("p2"))
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"decision\":\"approve\"}"))
          .andExpect(status().isOk());

      Map<String, Object> written = messageVariables("OwnerConfirmation", "p2");
      assertThat(written).containsOnlyKeys("ownerConfirmations");
      JsonNode confirmations = (JsonNode) written.get("ownerConfirmations");
      assertThat(confirmations.path("p2").path("status").asText()).isEqualTo("approved");
      assertThat(confirmations.has("p1")).isFalse();
      verify(engineClient, never()).setStringVariable(anyString(), anyString(), anyString());
      verify(caseLock).hold(eq(PI), any());
    }

    @Test
    void aDecisionTheEngineDidNotTakeCanBeSentAgain() throws Exception {
      stubCase(applicantOnly(), null, null);
      when(engineClient.correlateMessage(anyString(), anyString(), anyMap(), anyMap()))
          .thenThrow(new ResourceAccessException("engine down"))
          .thenReturn(true);

      approveAs("p1").andExpect(status().is5xxServerError());
      verify(engineClient, never()).setStringVariable(anyString(), anyString(), anyString());

      stubCase(applicantOnly(), null, null);
      approveAs("p1").andExpect(status().isOk());
    }

    @Test
    void aReasonTooLongForTheEngineIsRefusedBeforeAnythingIsWritten() throws Exception {
      stubCase(applicantOnly(), null, null);

      mockMvc
          .perform(
              post(BASE + "/{token}", token("p1"))
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"decision\":\"reject\",\"reason\":\"" + "x".repeat(1001) + "\"}"))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.message").value("The reason may have at most 1000 characters."));
      verify(engineClient, never()).correlateMessage(anyString(), anyString(), anyMap(), anyMap());
    }

    @Test
    void rejectFlagsTheCaseWithAReasonThatNamesNoOne() throws Exception {
      stubCase(applicantOnly(), null, null);
      when(engineClient.correlateMessage(anyString(), anyString(), anyMap(), anyMap()))
          .thenReturn(true);

      mockMvc
          .perform(
              post(BASE + "/{token}", token("p1"))
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"decision\":\"reject\",\"reason\":\" wrong VIN \"}"))
          .andExpect(status().isOk());

      assertThat(messageVariables("OwnerConfirmation", "p1"))
          .containsEntry("rejectedByOwner", true)
          .containsEntry("sendBackReason", "Owner rejected the application: wrong VIN")
          .containsKey("ownerConfirmations");
    }

    @Test
    void applicantLinkCannotSign() throws Exception {
      stubCase(applicantOnly(), null, null);

      mockMvc
          .perform(
              post(BASE + "/{token}", token("applicant"))
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"decision\":\"approve\"}"))
          .andExpect(status().isConflict())
          .andExpect(jsonPath("$.code").value("applicant_auto_confirmed"));
    }

    @Test
    void secondSignatureIsRefused() throws Exception {
      ObjectNode c = applicantOnly();
      c.set("p1", approved());
      stubCase(c, null, null);

      mockMvc
          .perform(
              post(BASE + "/{token}", token("p1"))
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"decision\":\"approve\"}"))
          .andExpect(status().isConflict())
          .andExpect(jsonPath("$.code").value("already_signed"));
    }

    @Test
    void sendToProcessNeedsEverySignature() throws Exception {
      ObjectNode c = applicantOnly();
      c.set("p1", approved());
      stubCase(c, null, null);

      mockMvc
          .perform(post(BASE + "/{token}/send", token("applicant")))
          .andExpect(status().isConflict())
          .andExpect(jsonPath("$.code").value("not_ready"));

      c.set("p2", approved());
      when(engineClient.correlateMessage(anyString(), anyString(), anyMap(), anyMap()))
          .thenReturn(true);
      mockMvc.perform(post(BASE + "/{token}/send", token("applicant"))).andExpect(status().isOk());
      verify(engineClient)
          .correlateMessage("SendToProcess", PI, Map.of(), Map.of("sentToProcess", true));
    }

    ResultActions approveAs(String partyId) throws Exception {
      return mockMvc.perform(
          post(BASE + "/{token}", token(partyId))
              .contentType(MediaType.APPLICATION_JSON)
              .content("{\"decision\":\"approve\"}"));
    }

    ObjectNode everyoneSigned() {
      ObjectNode c = applicantOnly();
      c.set("p1", approved());
      c.set("p2", approved());
      return c;
    }

    @Test
    void signingARejectedCaseIsRefused() throws Exception {
      stubCase(applicantOnly(), true, null);

      approveAs("p1")
          .andExpect(status().isConflict())
          .andExpect(jsonPath("$.code").value("already_rejected"))
          .andExpect(
              jsonPath("$.message").value("Another owner has already rejected this application."));
    }

    @Test
    void signingASentCaseIsRefused() throws Exception {
      stubCase(applicantOnly(), null, true);

      approveAs("p1")
          .andExpect(status().isConflict())
          .andExpect(jsonPath("$.code").value("already_sent"));
    }

    @Test
    void signingWhenTheCaseNoLongerWaitsIsRefused() throws Exception {
      stubCase(applicantOnly(), null, null);
      when(engineClient.correlateMessage(anyString(), anyString(), anyMap(), anyMap()))
          .thenReturn(false);

      approveAs("p1")
          .andExpect(status().isConflict())
          .andExpect(jsonPath("$.code").value("not_waiting"))
          .andExpect(
              jsonPath("$.message").value("This case is no longer waiting for owner signatures."));
    }

    @Test
    void sendingARejectedOrSentCaseIsRefused() throws Exception {
      stubCase(everyoneSigned(), true, null);
      mockMvc
          .perform(post(BASE + "/{token}/send", token("applicant")))
          .andExpect(status().isConflict())
          .andExpect(jsonPath("$.code").value("already_rejected"))
          .andExpect(
              jsonPath("$.message")
                  .value("This case was rejected by an owner and is back with the applicant."));

      stubCase(everyoneSigned(), null, true);
      mockMvc
          .perform(post(BASE + "/{token}/send", token("applicant")))
          .andExpect(status().isConflict())
          .andExpect(jsonPath("$.code").value("already_sent"));
    }

    @Test
    void sendingWhenTheCaseDoesNotWaitIsRefused() throws Exception {
      stubCase(everyoneSigned(), null, null);
      when(engineClient.correlateMessage(anyString(), anyString(), anyMap(), anyMap()))
          .thenReturn(false);

      mockMvc
          .perform(post(BASE + "/{token}/send", token("applicant")))
          .andExpect(status().isConflict())
          .andExpect(jsonPath("$.code").value("not_waiting"))
          .andExpect(
              jsonPath("$.message").value("This case is not waiting on a send-to-process signal."));
    }

    @Test
    void badDecisionIs400() throws Exception {
      mockMvc
          .perform(
              post(BASE + "/{token}", token("p1"))
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"decision\":\"reject\"}"))
          .andExpect(status().isBadRequest());
    }
  }

  @Nested
  class FounderFlow {

    static final String BASE = "/api/public/consent/founder";

    ObjectNode record;

    void stubCase(JsonNode signatures) {
      when(engineClient.findActiveById(PI))
          .thenReturn(new ProcessInstanceRef(PI, "businessRegistration"));
      when(engineClient.getRawVariable(PI, "consentRound")).thenReturn(ROUND);
      // The names are in the case record.
      ArrayNode ids = objectMapper.createArrayNode();
      ids.addObject().put("partyId", "p1");
      when(engineClient.getJsonVariable(PI, "additionalFounders")).thenReturn(ids);
      when(engineClient.getJsonVariable(PI, "founderSignatures")).thenReturn(signatures);
      record = objectMapper.createObjectNode();
      record.put("caseId", PI);
      record.put("companyName", "Näidis OÜ");
      record.put("applicantFirstName", "Frida");
      record.put("applicantLastName", "Asutaja");
      record.set("additionalFounders", parties("Karl Kaasasutaja", "karl@example.com"));
      when(registryClient.get("business-applications", PI)).thenAnswer(i -> Optional.of(record));
    }

    @Test
    void statusHasCompanyAndNoEmails() throws Exception {
      ObjectNode s = objectMapper.createObjectNode();
      s.set("applicant", approved());
      stubCase(s);

      String body =
          mockMvc
              .perform(
                  get(BASE + "/{token}/status", TestLinks.mint(PI, "applicant", "founder", ROUND)))
              .andExpect(status().isOk())
              .andExpect(jsonPath("$.details.companyName").value("Näidis OÜ"))
              .andExpect(jsonPath("$.current.isApplicant").value(true))
              .andExpect(jsonPath("$.parties.length()").value(2))
              .andExpect(jsonPath("$.parties[1].name").value("Karl Kaasasutaja"))
              .andReturn()
              .getResponse()
              .getContentAsString();

      assertThat(body).doesNotContain("karl@example.com").doesNotContain("\"token\"");
    }

    @Test
    void signCorrelatesOnThePartyFromTheToken() throws Exception {
      ObjectNode s = objectMapper.createObjectNode();
      s.set("applicant", approved());
      stubCase(s);
      when(engineClient.correlateMessage(anyString(), anyString(), anyMap(), anyMap()))
          .thenReturn(true);

      mockMvc
          .perform(
              post(BASE + "/{token}", TestLinks.mint(PI, "p1", "founder", ROUND))
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"decision\":\"approve\"}"))
          .andExpect(status().isOk());

      verify(engineClient)
          .correlateMessage(eq("FounderSignature"), eq(PI), eq(Map.of("partyId", "p1")), any());
    }

    @Test
    void theNamesComeFromTheRecordNeverFromEngineVariables() throws Exception {
      stubCase(objectMapper.createObjectNode());
      when(engineClient.getStringVariable(PI, "companyName")).thenReturn("Forged OÜ");
      when(engineClient.getStringVariable(PI, "applicantFirstName")).thenReturn("Mallory");

      mockMvc
          .perform(get(BASE + "/{token}/status", TestLinks.mint(PI, "p1", "founder", ROUND)))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.details.companyName").value("Näidis OÜ"))
          .andExpect(jsonPath("$.applicantName").value("Frida Asutaja"))
          .andExpect(jsonPath("$.current.name").value("Karl Kaasasutaja"));
    }

    @Test
    void aPartyMissingFromTheEnginesIdsIsAnUnknownLinkEvenIfTheRecordNamesIt() throws Exception {
      stubCase(objectMapper.createObjectNode());
      ((ArrayNode) record.get("additionalFounders"))
          .addObject()
          .put("partyId", "p2")
          .put("name", "Ghost")
          .put("email", "g@example.com");

      mockMvc
          .perform(get(BASE + "/{token}/status", TestLinks.mint(PI, "p2", "founder", ROUND)))
          .andExpect(status().isNotFound())
          .andExpect(jsonPath("$.code").value(NOT_FOUND_BODY));
    }

    @Test
    void anUnreachableRecordAnswers503AndNoNames() throws Exception {
      stubCase(objectMapper.createObjectNode());
      when(registryClient.get("business-applications", PI))
          .thenThrow(new RegistryException(RegistryException.Kind.UNAVAILABLE, "down"));

      String body =
          mockMvc
              .perform(get(BASE + "/{token}/status", TestLinks.mint(PI, "p1", "founder", ROUND)))
              .andExpect(status().isServiceUnavailable())
              .andExpect(jsonPath("$.code").value("unavailable"))
              .andReturn()
              .getResponse()
              .getContentAsString();
      assertThat(body).doesNotContain("Karl").doesNotContain("Frida");
    }

    @Test
    void aRejectionKeepsTheCoFoundersNameOutOfTheEngine() throws Exception {
      stubCase(objectMapper.createObjectNode());
      when(engineClient.correlateMessage(anyString(), anyString(), anyMap(), anyMap()))
          .thenReturn(true);

      mockMvc
          .perform(
              post(BASE + "/{token}", TestLinks.mint(PI, "p1", "founder", ROUND))
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"decision\":\"reject\",\"reason\":\"Capital too low\"}"))
          .andExpect(status().isOk());

      assertThat((String) messageVariables("FounderSignature", "p1").get("sendBackReason"))
          .isEqualTo("Co-founder rejected the registration: Capital too low")
          .doesNotContain("Karl", "Kaasasutaja", "karl@");
    }

    @Test
    void ownerTokenDoesNotOpenFounderEndpoints() throws Exception {
      stubCase(objectMapper.createObjectNode());

      mockMvc
          .perform(get(BASE + "/{token}/status", TestLinks.mint(PI, "p1", "owner", ROUND)))
          .andExpect(status().isNotFound())
          .andExpect(jsonPath("$.code").value(NOT_FOUND_BODY));
    }

    void stubFoundingDetails(StoredDocument articles) {
      ArrayNode board = objectMapper.createArrayNode();
      ObjectNode member = board.addObject();
      member.put("firstName", "Mari");
      member.put("lastName", "Juhataja");
      member.put("personalCode", "49001010000");
      record.put("shareCapital", 2500.0);
      record.set("boardMembers", board);
      when(engineClient.getStringVariable(PI, "aoaDocumentAttachmentId")).thenReturn(articles.id());
      when(documentServiceClient.find(articles.id())).thenReturn(Optional.of(articles));
    }

    StoredDocument articlesOf(String pi, String category) {
      return new StoredDocument(
          "doc-1",
          new StoredDocument.Owner("case", pi),
          category,
          "pohikiri.pdf",
          "application/pdf",
          "bart",
          null,
          Instant.now());
    }

    @Test
    void statusShowsWhatTheFounderIsSigningWithoutPersonalCodes() throws Exception {
      stubCase(objectMapper.createObjectNode());
      stubFoundingDetails(articlesOf(PI, ARTICLES));

      String body =
          mockMvc
              .perform(get(BASE + "/{token}/status", TestLinks.mint(PI, "p1", "founder", ROUND)))
              .andExpect(status().isOk())
              .andExpect(jsonPath("$.details.shareCapital").value(2500.0))
              .andExpect(jsonPath("$.details.boardMembers.length()").value(1))
              .andExpect(jsonPath("$.details.boardMembers[0].name").value("Mari Juhataja"))
              .andExpect(jsonPath("$.documents.articles").value("pohikiri.pdf"))
              .andReturn()
              .getResponse()
              .getContentAsString();

      assertThat(body).doesNotContain("49001010000").doesNotContain("process/");
    }

    void stubDocumentServiceDown() {
      stubFoundingDetails(articlesOf(PI, ARTICLES));
      when(documentServiceClient.find(any()))
          .thenThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE));
      when(engineClient.correlateMessage(anyString(), anyString(), anyMap(), anyMap()))
          .thenReturn(true);
    }

    @Test
    void nobodyIsAskedToSignADocumentThatCannotBeRead() throws Exception {
      stubCase(objectMapper.createObjectNode());
      stubDocumentServiceDown();

      mockMvc
          .perform(get(BASE + "/{token}/status", TestLinks.mint(PI, "p1", "founder", ROUND)))
          .andExpect(status().isServiceUnavailable());
    }

    @Test
    void aStoredDecisionIsAnsweredWithoutTheDocumentService() throws Exception {
      stubCase(objectMapper.createObjectNode());
      stubDocumentServiceDown();

      mockMvc
          .perform(
              post(BASE + "/{token}", TestLinks.mint(PI, "p1", "founder", ROUND))
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"decision\":\"approve\"}"))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.documents.articles").doesNotExist());

      verify(engineClient)
          .correlateMessage(eq("FounderSignature"), eq(PI), eq(Map.of("partyId", "p1")), any());
    }

    @Test
    void aSentCaseIsAnsweredWithoutTheDocumentService() throws Exception {
      ObjectNode signed = objectMapper.createObjectNode();
      signed.set("applicant", approved());
      signed.set("p1", approved());
      stubCase(signed);
      stubDocumentServiceDown();

      mockMvc
          .perform(post(BASE + "/{token}/send", TestLinks.mint(PI, "p1", "founder", ROUND)))
          .andExpect(status().isOk());

      verify(engineClient).correlateMessage(eq("SubmitToRegister"), eq(PI), anyMap(), anyMap());
    }

    @Test
    void articlesDownloadIsMintedForTheCaseInTheToken() throws Exception {
      stubCase(objectMapper.createObjectNode());
      StoredDocument articles = articlesOf(PI, ARTICLES);
      stubFoundingDetails(articles);
      when(documentServiceClient.downloadLink(articles.id()))
          .thenReturn(Optional.of(new DownloadUrl("https://s3/presigned", 60)));

      mockMvc
          .perform(
              get(
                  BASE + "/{token}/documents/articles/download-url",
                  TestLinks.mint(PI, "p1", "founder", ROUND)))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.url").value("https://s3/presigned"));
    }

    @Test
    void articlesOfAnotherCaseAreNotServed() throws Exception {
      stubCase(objectMapper.createObjectNode());
      stubFoundingDetails(articlesOf(OTHER_PI, ARTICLES));

      mockMvc
          .perform(
              get(
                  BASE + "/{token}/documents/articles/download-url",
                  TestLinks.mint(PI, "p1", "founder", ROUND)))
          .andExpect(status().isNotFound());
      verify(documentServiceClient, never()).downloadLink(any());
    }

    @Test
    void onlyTheArticlesUploadIsServed() throws Exception {
      stubCase(objectMapper.createObjectNode());
      stubFoundingDetails(articlesOf(PI, "applicant-id-document"));

      mockMvc
          .perform(
              get(
                  BASE + "/{token}/documents/articles/download-url",
                  TestLinks.mint(PI, "p1", "founder", ROUND)))
          .andExpect(status().isNotFound())
          .andExpect(jsonPath("$.code").value("not_found"))
          .andExpect(jsonPath("$.message").value("No such document on file."));
      verify(documentServiceClient, never()).downloadLink(any());
    }

    @Test
    void articlesDownloadNeedsAValidFounderToken() throws Exception {
      stubCase(objectMapper.createObjectNode());
      stubFoundingDetails(articlesOf(PI, ARTICLES));

      mockMvc
          .perform(
              get(
                  BASE + "/{token}/documents/articles/download-url",
                  TestLinks.mint(PI, "p1", "owner", ROUND)))
          .andExpect(status().isNotFound())
          .andExpect(jsonPath("$.code").value(NOT_FOUND_BODY));
      mockMvc
          .perform(
              get(
                  BASE + "/{token}/documents/articles/download-url",
                  TestLinks.mint(PI, "p1", "founder", ROUND - 1)))
          .andExpect(status().isNotFound());
      verify(documentServiceClient, never()).downloadLink(any());
    }

    @Test
    void documentTheDescriptorDoesNotDeclareIsNotServed() throws Exception {
      stubCase(objectMapper.createObjectNode());
      stubFoundingDetails(articlesOf(PI, ARTICLES));

      mockMvc
          .perform(
              get(
                  BASE + "/{token}/documents/id-card/download-url",
                  TestLinks.mint(PI, "p1", "founder", ROUND)))
          .andExpect(status().isNotFound());
      verify(documentServiceClient, never()).downloadLink(any());
    }

    @Test
    void unknownPurposeAnswersLikeAnUnknownLink() throws Exception {
      stubCase(objectMapper.createObjectNode());

      mockMvc
          .perform(
              get(
                  "/api/public/consent/witness/{token}/status",
                  TestLinks.mint(PI, "p1", "witness", ROUND)))
          .andExpect(status().isNotFound())
          .andExpect(jsonPath("$.code").value(NOT_FOUND_BODY));
    }
  }

  /** What the message that ended the party's wait carried. */
  @SuppressWarnings("unchecked")
  Map<String, Object> messageVariables(String message, String partyId) {
    ArgumentCaptor<Map<String, Object>> variables = ArgumentCaptor.forClass(Map.class);
    verify(engineClient)
        .correlateMessage(eq(message), eq(PI), eq(Map.of("partyId", partyId)), variables.capture());
    return variables.getValue();
  }

  private static long far() {
    return Instant.now().getEpochSecond() + 3600;
  }
}
