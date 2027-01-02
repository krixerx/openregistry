package com.openregistry.documents.templates;

import static org.assertj.core.api.Assertions.assertThat;

import com.openregistry.documents.ApiTest;
import com.openregistry.documents.Examples;
import com.openregistry.documents.MemoryFileStore;
import com.openregistry.documents.RendererStub;
import com.openregistry.documents.config.Caller;
import com.openregistry.documents.records.Document;
import com.openregistry.documents.records.DocumentRepository;
import com.openregistry.documents.records.Owner;
import com.openregistry.documents.records.OwnerType;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Creating a PDF: who may, with what data, and what is filed, sent on and logged. */
@ExtendWith(OutputCaptureExtension.class)
class GenerationTest extends ApiTest {

  private static final RendererStub RENDERER = new RendererStub();
  private static final String TOKEN = "AbCdEfGhIjKlMnOpQrStUv";
  private static final String PATH = "/v1/documents";
  private static final String PERSON = "7c9e6679-7425-40de-944b-e07fc1f90ae7";

  private final JsonMapper jsonMapper = new JsonMapper();

  GenerationTest(
      RestTestClient restTestClient,
      DocumentRepository documentRepository,
      MemoryFileStore memoryFileStore) {
    super(restTestClient, documentRepository, memoryFileStore);
  }

  @DynamicPropertySource
  static void renderer(DynamicPropertyRegistry properties) {
    RENDERER.register(properties);
    properties.add("app.portal-url", () -> "https://portal.example/");
  }

  @BeforeEach
  void reset() {
    RENDERER.reset();
  }

  static List<Examples> examples() throws IOException {
    return Examples.all();
  }

  private static ObjectNode request(String example) throws IOException {
    ObjectNode request =
        examples().stream().filter(e -> e.name().equals(example)).findFirst().get().request();
    request.remove(List.of("texts", "pages"));
    return request;
  }

  private void assertRefused(RestTestClient.ResponseSpec response, int status, String detail) {
    response
        .expectStatus()
        .isEqualTo(status)
        .expectBody()
        .jsonPath("$.detail")
        .value(String.class, text -> assertThat(text).contains(detail));
    assertThat(documentRepository.count()).isZero();
    assertThat(memoryFileStore.keys()).isEmpty();
  }

  private static void assertKeyTaken(RestTestClient.ResponseSpec response) {
    response
        .expectStatus()
        .isEqualTo(409)
        .expectBody()
        .jsonPath("$.code")
        .isEqualTo("request_key_taken");
  }

  @ParameterizedTest
  @MethodSource("examples")
  void everyExampleIsAcceptedAndFiled(Examples example) throws IOException {
    String id = id(post(ENGINE, PATH, request(example.name())).expectStatus().isCreated());

    Document filed = documentRepository.findById(id).orElseThrow();
    assertThat(filed.getTemplate()).isEqualTo(example.template());
    assertThat(filed.getOwner().id()).isEqualTo(example.ownerId());
    assertThat(filed.getCategory()).startsWith("generated-");
    assertThat(filed.getContentType()).isEqualTo("application/pdf");
    assertThat(filed.getCreatedBy()).isEqualTo(Caller.ENGINE);
    assertThat(memoryFileStore.content(filed.getS3Key())).asString().isEqualTo(RendererStub.PDF);
    assertThat(RENDERER.paths).containsExactly("/api/v1/genpdf/openregistry/" + example.template());
  }

  @Test
  void aRepeatedRequestGetsTheFirstDocumentWithoutRenderingAgain() throws IOException {
    ObjectNode request = request("vehicle-certificate.short");
    String first = id(post(ENGINE, PATH, request).expectStatus().isCreated());
    ((ObjectNode) request.at("/data/owner")).put("age", 37);

    assertThat(id(post(ENGINE, PATH, request).expectStatus().isOk())).isEqualTo(first);
    assertThat(documentRepository.count()).isOne();
    assertThat(RENDERER.paths).hasSize(1);
  }

  @Test
  void twoRequestKeysGiveTwoDocuments() throws IOException {
    ObjectNode request = request("vehicle-fee-invoice.short");
    String first = id(post(ENGINE, PATH, request.put("requestKey", "2026")));
    String second = id(post(ENGINE, PATH, request.put("requestKey", "2027")));
    assertThat(first).isNotEqualTo(second);
  }

  @Test
  void aDocumentOfAnotherTemplateIsNotReturnedInItsPlace() throws IOException {
    ObjectNode extract = request("bcard-extract.short");
    String first =
        id(post(ENGINE, PATH, request("vehicle-certificate.short")).expectStatus().isCreated());

    assertKeyTaken(post(ENGINE, PATH, extract));
    assertThat(documentRepository.findAll()).extracting(Document::getId).containsExactly(first);
    assertThat(memoryFileStore.keys()).hasSize(1);

    post(ENGINE, PATH, extract.put("requestKey", "extract")).expectStatus().isCreated();
  }

  @Test
  void anUploadUnderTheRequestKeyIsNotReturnedInItsPlace() throws IOException {
    ObjectNode request = request("vehicle-certificate.short");
    documentRepository.save(
        Document.upload(
            new Owner(OwnerType.CASE, request.at("/owner/id").asString()),
            "generated-certificate",
            "applicant-id-document",
            "id.pdf",
            "application/pdf",
            "bart",
            Caller.ENGINE));

    assertKeyTaken(post(ENGINE, PATH, request));
    assertThat(documentRepository.count()).isOne();
    assertThat(memoryFileStore.keys()).isEmpty();
  }

  @Test
  void aDocumentOfAnotherTemplateFiledMeanwhileIsNotReturnedEither() throws IOException {
    ObjectNode certificate = request("vehicle-certificate.short");
    ObjectNode extract = request("bcard-extract.short");
    AtomicBoolean once = new AtomicBoolean();
    RENDERER.meanwhile(
        () -> {
          if (once.compareAndSet(false, true)) {
            post(ENGINE, PATH, certificate).expectStatus().isCreated();
          }
        });

    assertKeyTaken(post(ENGINE, PATH, extract));
    assertThat(documentRepository.findAll())
        .extracting(Document::getTemplate)
        .containsExactly("vehicle-certificate");
    assertThat(memoryFileStore.keys()).hasSize(1);
  }

  @Test
  void theBackendMayNotMakeACertificate() throws IOException {
    assertRefused(
        post(BACKEND, PATH, request("vehicle-certificate.short")), 403, "may not use the template");
    assertThat(RENDERER.paths).isEmpty();
  }

  @Test
  void aCertificateIsNotForACompany() throws IOException {
    ObjectNode request = request("vehicle-certificate.short");
    request.set("owner", jsonMapper.valueToTree(owner("company", "12345678")));
    assertRefused(post(ENGINE, PATH, request), 400, "this type of owner");
  }

  @ParameterizedTest
  @ValueSource(strings = {"ar", "EN", "", "es/../x"})
  void aLanguageTheTemplateLacksIsRefused(String language) throws IOException {
    assertRefused(
        post(ENGINE, PATH, request("vehicle-certificate.short").put("language", language)),
        400,
        "does not exist in this language");
  }

  @Test
  void anUnknownTemplateIsRefusedWithoutItsName() throws IOException {
    ObjectNode request = request("vehicle-certificate.short").put("template", "../secret");
    assertRefused(post(ENGINE, PATH, request), 400, "No such template.");
  }

  @Test
  void htmlIsRefused() throws IOException {
    ObjectNode beside = request("vehicle-certificate.short").put("html", "<h1>x</h1>");
    assertRefused(post(ENGINE, PATH, beside), 400, "not accepted");
    ObjectNode inside = request("vehicle-certificate.short");
    ((ObjectNode) inside.get("data")).put("html", "<h1>x</h1>");
    assertRefused(post(ENGINE, PATH, inside), 400, "invalid in data: html.");
  }

  /** The service alone sets the brand and the marks. */
  @ParameterizedTest
  @ValueSource(strings = {"brand", "marks", "portal", "reference"})
  void aCallerCannotSetWhatTheServiceSets(String field) throws IOException {
    ObjectNode request = request("vehicle-certificate.short");
    ((ObjectNode) request.get("data")).put(field, "forged");
    assertRefused(post(ENGINE, PATH, request), 400, "invalid in data: " + field + ".");
  }

  @Test
  void aMissingAndAWrongFieldAreNamedWithoutTheirValues(CapturedOutput log) throws IOException {
    ObjectNode request = request("vehicle-fee-invoice.short");
    ((ObjectNode) request.get("data")).remove("stateFee");
    ((ObjectNode) request.at("/data/vehicle")).put("declaredValue", "38,000 EUR");
    post(ENGINE, PATH, request)
        .expectStatus()
        .isBadRequest()
        .expectBody(String.class)
        .value(
            body ->
                assertThat(body)
                    .contains("stateFee", "vehicle.declaredValue")
                    .doesNotContain("38,000"));
    assertThat(log).contains("vehicle.declaredValue").doesNotContain("38,000");
  }

  @Test
  void anUnknownFieldsNameCannotWriteIntoTheLog(CapturedOutput log) throws IOException {
    ObjectNode request = request("vehicle-fee-invoice.short");
    ((ObjectNode) request.get("data")).put("x\nforged line", 1);
    assertRefused(post(ENGINE, PATH, request), 400, "invalid in data: ?.");
    assertThat(log).doesNotContain("forged line");
  }

  @Test
  void theFileNameComesFromTheTemplateInTheDocumentsLanguage() throws IOException {
    ObjectNode request = request("business-fee-invoice.short").put("language", "es");
    ((ObjectNode) request.at("/data/company")).put("name", "A/B: \"Trade\"\r\n\u0000 Õun");
    String id = id(post(ENGINE, PATH, request).expectStatus().isCreated());
    assertThat(documentRepository.findById(id).orElseThrow().getFilename())
        .isEqualTo("factura-tarifa-estatal-A_B_ _Trade____ Õun.pdf");
    assertThat(RENDERER.paths)
        .containsExactly("/api/v1/genpdf/openregistry/business-fee-invoice_es");
  }

  @Test
  void aLongNameStillFitsTheRecord() throws IOException {
    ObjectNode request = request("business-fee-invoice.short");
    ((ObjectNode) request.at("/data/company")).put("name", "𠮷".repeat(400));
    String id = id(post(ENGINE, PATH, request).expectStatus().isCreated());
    assertThat(documentRepository.findById(id).orElseThrow().getFilename())
        .hasSizeLessThan(256)
        .endsWith("𠮷.pdf");
  }

  @Test
  void theTokenReachesTheRendererOnlyAsAQrCode(CapturedOutput log) throws IOException {
    post(ENGINE, PATH, request("vehicle-certificate.short")).expectStatus().isCreated();

    String sent = RENDERER.bodies.getFirst();
    assertThat(sent).doesNotContain(TOKEN);
    JsonNode input = jsonMapper.readTree(sent);
    assertThat(input.at("/marks/qr").asString()).startsWith("<svg ");
    assertThat(input.at("/portal").asString()).isEqualTo("https://portal.example");
    assertThat(log).doesNotContain(TOKEN, "Bart Simpson");
  }

  @ParameterizedTest
  @CsvSource({
    "408, timeout, 503, renderer_unavailable",
    "503, overloaded, 503, renderer_unavailable",
    "500, generation-failed, 502, render_failed",
    "404, not-found, 502, render_failed",
    "413, payload-too-large, 502, render_failed"
  })
  void aRendererFailureIsPassedOnAndLoggedWithoutItsDetail(
      int renderer, String type, int status, String code, CapturedOutput log) throws IOException {
    RENDERER.answer(
        renderer,
        "{\"type\":\"urn:pdfgenrs:error:%s\",\"detail\":\"no glyph in Bart Simpson\"}"
            .formatted(type));
    post(ENGINE, PATH, request("vehicle-certificate.short"))
        .expectStatus()
        .isEqualTo(status)
        .expectBody(String.class)
        .value(body -> assertThat(body).contains(code).doesNotContain("glyph", "Bart"));
    assertThat(log)
        .contains("Rendering vehicle-certificate for CASE a1b2c3d4")
        .contains(renderer + " " + type)
        .doesNotContain("glyph", "Bart Simpson", TOKEN);
    assertThat(documentRepository.count()).isZero();
    assertThat(memoryFileStore.keys()).isEmpty();
  }

  @Test
  void aRendererThatDoesNotAnswerIsUnavailableAndNothingIsFiled(CapturedOutput log)
      throws IOException {
    RENDERER.cut();
    post(ENGINE, PATH, request("vehicle-certificate.short"))
        .expectStatus()
        .isEqualTo(503)
        .expectBody(String.class)
        .value(body -> assertThat(body).contains("renderer_unavailable"));
    assertThat(log).contains("failed: no-answer").doesNotContain("Bart Simpson", TOKEN);
    assertThat(documentRepository.count()).isZero();
    assertThat(memoryFileStore.keys()).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"2026-13-01", "2026-12-32", "2026-00-10", "23.12.2026"})
  void aDateThatDoesNotExistIsRefused(String date) throws IOException {
    ObjectNode request = request("vehicle-certificate.short");
    ((ObjectNode) request.at("/data/certificate")).put("issuedOn", date);
    assertRefused(post(ENGINE, PATH, request), 400, "certificate.issuedOn");
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "%PD", "<html>no pdf</html>"})
  void anAnswerThatIsNoPdfIsNotFiled(String answer) throws IOException {
    RENDERER.answer(200, answer);
    post(ENGINE, PATH, request("vehicle-certificate.short")).expectStatus().isEqualTo(502);
    assertThat(memoryFileStore.keys()).isEmpty();
  }

  @Test
  void aDocumentForAPersonNamesTheUserAndNoCase() {
    Map<String, Object> request = new HashMap<>();
    request.put("template", "test-letter");
    request.put("owner", owner("person", PERSON));
    request.put("requestedBy", "bart");
    request.put("language", null);
    request.put("requestKey", null);
    request.put("data", Map.of("subject", "Hello"));

    String id = id(post(BACKEND, PATH, request).expectStatus().isCreated());

    get(BACKEND, PATH + "/" + id)
        .expectStatus()
        .isOk()
        .expectBody()
        .jsonPath("$.owner.type")
        .isEqualTo("person")
        .jsonPath("$.owner.id")
        .isEqualTo(PERSON)
        .jsonPath("$.requestedBy")
        .isEqualTo("bart")
        .jsonPath("$.filename")
        .isEqualTo("letter-Hello.pdf");
    Document filed = documentRepository.findById(id).orElseThrow();
    assertThat(filed.getCreatedBy()).isEqualTo(Caller.BACKEND);
    assertThat(filed.getS3Key()).startsWith("person/" + PERSON + "/");
  }
}
