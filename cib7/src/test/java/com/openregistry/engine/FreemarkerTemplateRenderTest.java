package com.openregistry.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.openregistry.engine.documents.DocumentRenderer;
import com.openregistry.engine.links.CapabilityLinks;
import com.openregistry.engine.records.RecordSource;
import freemarker.template.Configuration;
import freemarker.template.Template;
import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.cibseven.bpm.engine.delegate.DelegateExecution;
import org.cibseven.bpm.engine.variable.Variables;
import org.cibseven.spin.Spin;
import org.junit.jupiter.api.Test;

/**
 * The core's {@code documents} bean and PDF helper as the pack's templates use them: PDF documents
 * HTML-escape every value and carry the pack's brand, case variables cannot shadow the beans, and
 * document names stay in their folder. What each pack template sends is its spec's examples, run by
 * {@code TemplateExamplesTest} (a pack check).
 */
class FreemarkerTemplateRenderTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final String PI = "a1b2c3d4-e5f6-7890-abcd-ef1234567890";

  private static final Configuration FREEMARKER = buildConfiguration();

  private static Configuration buildConfiguration() {
    Configuration cfg = new Configuration(Configuration.VERSION_2_3_31);
    cfg.setClassLoaderForTemplateLoading(
        FreemarkerTemplateRenderTest.class.getClassLoader(), "templates");
    cfg.setDefaultEncoding("UTF-8");
    cfg.setLocale(Locale.US);
    return cfg;
  }

  /** Stand-in for the DelegateExecution the connector exposes as {@code execution}. */
  static DelegateExecution fakeExecution() {
    DelegateExecution execution = mock(DelegateExecution.class);
    when(execution.getProcessInstanceId()).thenReturn(PI);
    when(execution.getVariable(CapabilityLinks.ROUND_VARIABLE)).thenReturn(1_700_000_000_000L);
    return execution;
  }

  static final CapabilityLinks LINKS =
      new CapabilityLinks(
          "test-secret",
          Duration.ofDays(14),
          Duration.ofDays(30),
          Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC));

  /** The case record the documents read, as the {@code records} bean answers it. */
  static final RecordSource RECORDS =
      execution ->
          Map.ofEntries(
              Map.entry("firstName", "Ants"),
              Map.entry("lastName", "Avaldaja"),
              Map.entry("age", 34),
              Map.entry(
                  "additionalOwners",
                  List.of(
                      Map.of("partyId", "p1", "name", "Olga Omanik", "email", "olga@example.com"))),
              Map.entry("companyName", "Näidis OÜ"),
              Map.entry("shareCapital", 2500),
              Map.entry("applicantFirstName", "Frida"),
              Map.entry("applicantLastName", "Asutaja"),
              Map.entry("applicantEmail", "frida@example.com"),
              Map.entry(
                  "boardMembers",
                  List.of(
                      Map.of(
                          "firstName",
                          "Mari",
                          "lastName",
                          "Maasikas",
                          "personalCode",
                          "48001010000"))),
              Map.entry(
                  "additionalFounders",
                  List.of(
                      Map.of(
                          "partyId",
                          "p1",
                          "name",
                          "Karl Kaasasutaja",
                          "email",
                          "karl@example.com"))));

  static final String HOSTILE_NAME = "Ka\"rl \\ O'Kaasa\nsutaja";
  static final String HOSTILE_FIRST = "An\"ts\\";
  static final String HOSTILE_LAST = "Ava\nldaja\t<b>";
  static final String HOSTILE_EMAIL = "an\"ts@example.com";

  /** A case record whose applicant-typed values carry quotes, backslashes, newlines and markup. */
  static final RecordSource HOSTILE_RECORDS =
      execution ->
          Map.ofEntries(
              Map.entry("firstName", HOSTILE_FIRST),
              Map.entry("lastName", HOSTILE_LAST),
              Map.entry("applicantEmail", HOSTILE_EMAIL),
              Map.entry("age", 34),
              Map.entry(
                  "additionalOwners",
                  List.of(Map.of("partyId", "p1", "name", HOSTILE_NAME, "email", HOSTILE_EMAIL))),
              Map.entry("companyName", "Näidis \"Quoted\" \\ OÜ"),
              Map.entry("shareCapital", 2500),
              Map.entry("applicantFirstName", HOSTILE_FIRST),
              Map.entry("applicantLastName", HOSTILE_LAST),
              Map.entry(
                  "boardMembers",
                  List.of(
                      Map.of(
                          "firstName",
                          "Ma\"ri",
                          "lastName",
                          "Maa\nsikas",
                          "personalCode",
                          "48001010000"))),
              Map.entry(
                  "additionalFounders",
                  List.of(Map.of("partyId", "p1", "name", HOSTILE_NAME, "email", HOSTILE_EMAIL))));

  /** The engine's `documents` bean, reading documents/ and branding/ from the classpath. */
  static final DocumentRenderer DOCUMENTS = documentsReading(RECORDS);

  static final DocumentRenderer HOSTILE_DOCUMENTS = documentsReading(HOSTILE_RECORDS);

  private static DocumentRenderer documentsReading(RecordSource records) {
    return new DocumentRenderer(
        Map.<String, Object>of(
                "frontendBaseUrl", "http://localhost:3000", "links", LINKS, "records", records)
            ::get,
        "documents",
        "branding");
  }

  /**
   * Adds the `documents` bean and lets the fake execution hand the model's variables to it, as
   * {@code execution.getVariables()} does in the engine.
   */
  private static Map<String, Object> withDocuments(
      Map<String, Object> m, DocumentRenderer documents) {
    m.put("documents", documents);
    DelegateExecution execution = (DelegateExecution) m.get("execution");
    when(execution.getVariables()).thenReturn(Variables.fromMap(m));
    return m;
  }

  private static Object spinJson(Object value) {
    try {
      return Spin.JSON(MAPPER.writeValueAsString(value));
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Variables shared by both models — ids, URLs, helper beans, PDF bytes. */
  private static Map<String, Object> baseModel() {
    Map<String, Object> m = new HashMap<>();
    m.put("execution", fakeExecution());
    m.put("pdf", new PdfHelper());
    m.put("links", LINKS);
    m.put("frontendBaseUrl", "http://localhost:3000");
    m.put("initiator", "lisa");
    m.put("applicantEmail", "ants@example.com");
    m.put("autoDecision", "approve");
    m.put("decision", "approve");
    m.put("applicantResidency", "e-resident");
    m.put("objectId", "VIN-1234567");
    m.put("stateFee", 75.0);
    m.put("approvalPdfBytes", "fake-approval-pdf".getBytes(StandardCharsets.UTF_8));
    m.put("feeInvoicePdfBytes", "fake-invoice-pdf".getBytes(StandardCharsets.UTF_8));
    m.put("bcardPdfBytes", "fake-bcard-pdf".getBytes(StandardCharsets.UTF_8));
    m.put("certificatePdfBytes", "fake-certificate-pdf".getBytes(StandardCharsets.UTF_8));
    m.put("permitPdfBytes", "fake-permit-pdf".getBytes(StandardCharsets.UTF_8));
    return m;
  }

  static Map<String, Object> cleanModel() {
    Map<String, Object> m = baseModel();
    m.put("records", RECORDS);
    m.put("firstName", "Ants");
    m.put("lastName", "Avaldaja");
    m.put("applicantFirstName", "Frida");
    m.put("applicantLastName", "Asutaja");
    m.put("companyName", "Näidis OÜ");
    m.put("vehicleMake", "Škoda");
    m.put("certificateToken", "Zk3-uQ_9bXv0LmT7rYpAeg");
    m.put("certificateNumber", "EEA1B2C3D4");
    m.put("certificateIssuedOn", "2026-12-23");
    m.put("vehicleModel", "Octavia");
    m.put("sendBackReason", "Please fix the share capital.");
    m.put("price", 38_000);
    m.put("shareCapital", 2_500);
    m.put(
        "additionalOwners",
        spinJson(
            List.of(Map.of("name", "Olga Omanik", "email", "olga@example.com", "partyId", "p1"))));
    m.put(
        "additionalFounders",
        spinJson(
            List.of(
                Map.of("name", "Karl Kaasasutaja", "email", "karl@example.com", "partyId", "p1"))));
    m.put(
        "boardMembers",
        spinJson(
            List.of(
                Map.of(
                    "firstName", "Mari", "lastName", "Maasikas", "personalCode", "48001010000"))));
    m.put(
        "owner",
        spinJson(Map.of("name", "Olga Omanik", "email", "olga@example.com", "partyId", "p1")));
    m.put(
        "founder",
        spinJson(Map.of("name", "Karl Kaasasutaja", "email", "karl@example.com", "partyId", "p1")));
    m.put(
        "pendingIdDocument",
        spinJson(
            Map.of(
                "pendingKey",
                "pending/lisa/u1/id.png",
                "filename",
                "id.png",
                "contentType",
                "image/png")));
    m.put(
        "pendingAoaDocument",
        spinJson(
            Map.of(
                "pendingKey",
                "pending/lisa/u2/aoa.pdf",
                "filename",
                "aoa.pdf",
                "contentType",
                "application/pdf")));
    return withDocuments(m, DOCUMENTS);
  }

  static Map<String, Object> hostileModel() {
    Map<String, Object> m = baseModel();
    m.put("records", HOSTILE_RECORDS);
    m.put("firstName", "An\"ts\\");
    m.put("lastName", "Ava\nldaja\t<b>");
    m.put("applicantFirstName", "Fri\"da");
    m.put("applicantLastName", "Asu\\taja");
    m.put("companyName", "Näidis \"Quoted\" \\ OÜ");
    m.put("vehicleMake", "Ško\"da");
    m.put("certificateToken", "Zk3\"<b>");
    m.put("certificateNumber", "EE\"<b>");
    m.put("certificateIssuedOn", "2026-12-23");
    m.put("vehicleModel", "Octa\nvia\t<b>");
    m.put("sendBackReason", "Line one,\nthen \"line two\" with a \\ backslash.");
    // Numerics as locale-formatted Strings — the engine→FreeMarker shape
    // the ?is_number coercion blocks defend against.
    m.put("price", "38,000");
    m.put("shareCapital", "2,500");
    m.put(
        "additionalOwners",
        spinJson(
            List.of(Map.of("name", HOSTILE_NAME, "email", "olga@example.com", "partyId", "p1"))));
    m.put(
        "additionalFounders",
        spinJson(
            List.of(Map.of("name", HOSTILE_NAME, "email", "karl@example.com", "partyId", "p1"))));
    m.put(
        "boardMembers",
        spinJson(
            List.of(
                Map.of(
                    "firstName",
                    "Ma\"ri",
                    "lastName",
                    "Maa\nsikas",
                    "personalCode",
                    "48001010000"))));
    m.put(
        "owner",
        spinJson(Map.of("name", HOSTILE_NAME, "email", "olga@example.com", "partyId", "p1")));
    m.put(
        "founder",
        spinJson(Map.of("name", HOSTILE_NAME, "email", "karl@example.com", "partyId", "p1")));
    m.put(
        "pendingIdDocument",
        spinJson(
            Map.of(
                "pendingKey",
                "pending/lisa/u1/id.png",
                "filename",
                "evil \"name\".png",
                "contentType",
                "image/png")));
    m.put(
        "pendingAoaDocument",
        spinJson(
            Map.of(
                "pendingKey",
                "pending/lisa/u2/aoa.pdf",
                "filename",
                "aoa\n.pdf",
                "contentType",
                "application/pdf")));
    return withDocuments(m, HOSTILE_DOCUMENTS);
  }

  private static String render(String templateName, Map<String, Object> model) throws Exception {
    Template template = FREEMARKER.getTemplate(templateName);
    StringWriter out = new StringWriter();
    template.process(model, out);
    return out.toString();
  }

  @Test
  void aFounderSigningMailForAPartyTheRecordDoesNotHoldStopsWithItsCause() {
    Map<String, Object> m = cleanModel();
    m.put("founder", spinJson(Map.of("partyId", "p9")));

    assertThatThrownBy(() -> render("founder-signing-email.json.ftl", m))
        .isInstanceOf(freemarker.core.StopException.class)
        .hasMessageContaining("No co-founder with partyId p9")
        .message()
        .doesNotContain("Karl", "karl@");
  }

  @Test
  void aFounderSigningMailForAPartyWithoutAnEmailStops() {
    Map<String, Object> m = cleanModel();
    m.put(
        "records",
        (RecordSource)
            execution ->
                Map.of("additionalFounders", List.of(Map.of("partyId", "p1", "name", "Karl"))));
    m.put("founder", spinJson(Map.of("partyId", "p1")));

    assertThatThrownBy(() -> render("founder-signing-email.json.ftl", m))
        .isInstanceOf(freemarker.core.StopException.class)
        .hasMessageContaining("partyId p1");
  }

  @Test
  void aFounderSigningMailForAKnownPartyGoesToItsEmail() throws Exception {
    Map<String, Object> m = cleanModel();
    m.put("founder", spinJson(Map.of("partyId", "p1")));

    assertThat(render("founder-signing-email.json.ftl", m)).contains("karl@example.com");
  }

  @Test
  void anOwnerSigningMailForAPartyTheRecordDoesNotHoldStopsWithItsCause() {
    Map<String, Object> m = cleanModel();
    m.put("owner", spinJson(Map.of("partyId", "p9")));

    assertThatThrownBy(() -> render("owner-confirmation-email.json.ftl", m))
        .isInstanceOf(freemarker.core.StopException.class)
        .hasMessageContaining("No co-owner with partyId p9")
        .message()
        .doesNotContain("Olga", "olga@");
  }

  @Test
  void anOwnerSigningMailForAPartyWithoutAnEmailStops() {
    Map<String, Object> m = cleanModel();
    m.put(
        "records",
        (RecordSource)
            execution ->
                Map.of("additionalOwners", List.of(Map.of("partyId", "p1", "name", "Olga"))));
    m.put("owner", spinJson(Map.of("partyId", "p1")));

    assertThatThrownBy(() -> render("owner-confirmation-email.json.ftl", m))
        .isInstanceOf(freemarker.core.StopException.class)
        .hasMessageContaining("partyId p1");
  }

  @Test
  void anOwnerSigningMailForAKnownPartyGoesToItsEmail() throws Exception {
    Map<String, Object> m = cleanModel();
    m.put("owner", spinJson(Map.of("partyId", "p1")));

    assertThat(render("owner-confirmation-email.json.ftl", m)).contains("olga@example.com");
  }

  @Test
  void hostileRecordValuesStayInsideTheirRecipient() throws Exception {
    String applicant = HOSTILE_FIRST + " " + HOSTILE_LAST;
    Map<String, String> expectedName =
        Map.of(
            "owner-confirmation-email.json.ftl", HOSTILE_NAME,
            "founder-signing-email.json.ftl", HOSTILE_NAME,
            "approval-email.json.ftl", applicant,
            "applicant-tracking-email.json.ftl", applicant,
            "vehicle-sendback-email.json.ftl", applicant,
            "founder-tracking-email.json.ftl", applicant,
            "business-approval-email.json.ftl", applicant);
    for (Map.Entry<String, String> template : expectedName.entrySet()) {
      Map<String, Object> m = hostileModel();
      m.put("owner", spinJson(Map.of("partyId", "p1")));
      m.put("founder", spinJson(Map.of("partyId", "p1")));

      var to = MAPPER.readTree(render(template.getKey(), m)).path("to");

      assertThat(to.size()).as(template.getKey()).isEqualTo(1);
      assertThat(to.get(0).path("email").asText()).as(template.getKey()).isEqualTo(HOSTILE_EMAIL);
      assertThat(to.get(0).path("name").asText())
          .as(template.getKey())
          .isEqualTo(template.getValue());
    }
  }

  /** PDF documents are .ftlh: every value is HTML-escaped without a ?html in the document. */
  @Test
  void pdfDocumentsEscapeValuesForHtml() throws Exception {
    String html =
        MAPPER.readTree(render("approval-pdf.json.ftl", hostileModel())).path("html").asText();

    assertTrue(html.contains("ldaja\t&lt;b&gt;"), html);
    assertTrue(html.contains("via\t&lt;b&gt;"), html);
    assertFalse(html.contains("<b>"), "a variable's markup reached the PDF");
  }

  /** Every PDF carries the pack's brand: the portal name and the logo, inlined as a data URI. */
  @Test
  void pdfDocumentsCarryTheBrand() throws Exception {
    for (String template :
        List.of(
            "approval-pdf.json.ftl",
            "certificate-pdf.json.ftl",
            "bcard-pdf.json.ftl",
            "business-fee-invoice-pdf.json.ftl")) {
      String html = MAPPER.readTree(render(template, cleanModel())).path("html").asText();
      assertTrue(html.contains("Issued through OpenRegistry"), template);
      assertTrue(html.contains("<img src=\"data:image/svg+xml;base64,"), template);
    }
  }

  /**
   * A case variable cannot stand in for the brand or the link minting: `brand`, `links` and
   * `execution` are set after the variables (docs/security.md rule 2).
   */
  @Test
  void variablesCannotShadowDocumentBeans() throws Exception {
    Map<String, Object> m = cleanModel();
    m.put("brand", Map.of("name", "Evil Corp", "primary", "red;}", "logo", "javascript:x"));
    m.put("links", "not the links bean");
    withDocuments(m, DOCUMENTS);
    DelegateExecution execution = (DelegateExecution) m.get("execution");

    String html = DOCUMENTS.html("vehicle-certificate", execution);
    assertTrue(html.contains("Issued through OpenRegistry"), html);
    assertFalse(html.contains("Evil Corp"), html);
    String text = DOCUMENTS.text("vehicle-approval", execution);
    assertTrue(text.matches("(?s).*/pay/[A-Za-z0-9_-]+[.][A-Za-z0-9_-]+.*"), text);
  }

  @Test
  void documentNamesCannotLeaveTheirFolder() {
    DelegateExecution execution = (DelegateExecution) cleanModel().get("execution");
    for (String name : List.of("../templates/approval-email.json", "Pdf", "a/b", "")) {
      assertThrows(IllegalArgumentException.class, () -> DOCUMENTS.html(name, execution), name);
    }
  }

  @Test
  void pdfHelperEncodeDecodeRoundTrips() {
    PdfHelper pdf = new PdfHelper();
    byte[] bytes = "some pdf bytes  ÿ".getBytes(StandardCharsets.ISO_8859_1);
    assertEquals(
        new String(bytes, StandardCharsets.ISO_8859_1),
        new String(pdf.decode(pdf.encode(bytes)), StandardCharsets.ISO_8859_1));
  }
}
