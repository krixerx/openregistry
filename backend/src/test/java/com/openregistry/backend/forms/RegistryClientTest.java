package com.openregistry.backend.forms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The registry token goes only to the registry's own functions, no redirect is followed, and
 * refusals differ from failures.
 */
class RegistryClientTest {

  private static final String TOKEN = "backend-token-for-tests";

  private HttpServer server;
  private HttpServer elsewhere;
  private RegistryClient registryClient;
  private final Map<String, String[]> answers = new ConcurrentHashMap<>();
  private final List<String> authorizations = new CopyOnWriteArrayList<>();
  private final List<String> bodies = new CopyOnWriteArrayList<>();
  private final List<String> elsewhereAuthorizations = new CopyOnWriteArrayList<>();
  private final ObjectMapper objectMapper = new ObjectMapper();

  @BeforeEach
  void setUp() throws IOException {
    elsewhere = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    elsewhere.createContext(
        "/",
        ex -> {
          elsewhereAuthorizations.add(
              String.valueOf(ex.getRequestHeaders().getFirst("Authorization")));
          byte[] body = "{\"caseId\":\"stolen\"}".getBytes(StandardCharsets.UTF_8);
          ex.sendResponseHeaders(200, body.length);
          ex.getResponseBody().write(body);
          ex.close();
        });
    elsewhere.start();
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/",
        ex -> {
          authorizations.add(String.valueOf(ex.getRequestHeaders().getFirst("Authorization")));
          bodies.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
          String[] answer =
              answers.getOrDefault(ex.getRequestURI().getPath(), new String[] {"200", "{}"});
          if (answer[0].equals("302")) {
            ex.getResponseHeaders().add("Location", answer[1]);
            ex.sendResponseHeaders(302, -1);
            ex.close();
            return;
          }
          byte[] body = answer[1].getBytes(StandardCharsets.UTF_8);
          ex.sendResponseHeaders(Integer.parseInt(answer[0]), body.length);
          ex.getResponseBody().write(body);
          ex.close();
        });
    server.start();
    registryClient = new RegistryClient("http://127.0.0.1:" + server.getAddress().getPort(), TOKEN);
  }

  @AfterEach
  void tearDown() {
    server.stop(0);
    elsewhere.stop(0);
  }

  @Test
  void aRecordIsReadWithTheBackendToken() {
    answers.put("/rpc/get_test_cases", new String[] {"200", "{\"caseId\":\"pi-1\"}"});

    assertThat(registryClient.get("test-cases", "pi-1"))
        .get()
        .extracting(r -> r.path("caseId").asString())
        .isEqualTo("pi-1");
    assertThat(authorizations).containsExactly("Bearer " + TOKEN);
    assertThat(bodies).containsExactly("{\"case_id\":\"pi-1\"}");
  }

  @Test
  void aSubmitCarriesTheOperationIdMetaAndRow() {
    answers.put("/rpc/submit_test_cases", new String[] {"200", "{\"caseId\":\"pi-1\"}"});
    ObjectNode meta = objectMapper.createObjectNode().put("formId", "case-form");
    ObjectNode row = objectMapper.createObjectNode().put("title", "Acme");

    registryClient.submit("test-cases", "pi-1", "task-1", meta, row);

    assertThat(objectMapper.readTree(bodies.get(0)))
        .isEqualTo(
            objectMapper.readTree(
                "{\"case_id\":\"pi-1\",\"operation_id\":\"task-1\","
                    + "\"meta\":{\"formId\":\"case-form\"},\"row\":{\"title\":\"Acme\"}}"));
  }

  @Test
  void aRedirectIsNotFollowedAndTheTokenGoesNowhereElse() {
    answers.put(
        "/rpc/get_test_cases",
        new String[] {"302", "http://127.0.0.1:" + elsewhere.getAddress().getPort() + "/rpc/x"});

    assertThatThrownBy(() -> registryClient.get("test-cases", "pi-1"))
        .isInstanceOf(RegistryException.class)
        .extracting(e -> ((RegistryException) e).kind())
        .isEqualTo(RegistryException.Kind.UNAVAILABLE);
    assertThat(elsewhereAuthorizations).isEmpty();
  }

  @Test
  void theTokenIsAttachedOnlyToTheRegistrysOwnFunctions() {
    RegistryBearerInterceptor registryBearerInterceptor =
        new RegistryBearerInterceptor("http://registry:3000", TOKEN);

    assertThat(
            registryBearerInterceptor.isRegistryFunction(
                URI.create("http://registry:3000/rpc/get_test_cases")))
        .isTrue();
    assertThat(
            registryBearerInterceptor.isRegistryFunction(
                URI.create("http://evil:3000/rpc/get_test_cases")))
        .isFalse();
    assertThat(
            registryBearerInterceptor.isRegistryFunction(
                URI.create("http://registry:3001/rpc/get_test_cases")))
        .isFalse();
    assertThat(
            registryBearerInterceptor.isRegistryFunction(
                URI.create("https://registry:3000/rpc/get_test_cases")))
        .isFalse();
    assertThat(
            registryBearerInterceptor.isRegistryFunction(
                URI.create("http://registry:3000/data_cases")))
        .isFalse();
    assertThat(
            registryBearerInterceptor.isRegistryFunction(
                URI.create("http://registry:3000/rpc/get?select=*")))
        .isFalse();
    assertThat(
            registryBearerInterceptor.isRegistryFunction(
                URI.create("http://u:p@registry:3000/rpc/get_test_cases")))
        .isFalse();
  }

  @Test
  void anAbsentRecordIsEmptyButAFailureIsNot() {
    answers.put(
        "/rpc/get_test_cases",
        new String[] {"404", "{\"code\":\"PT404\",\"message\":\"not_found\"}"});
    assertThat(registryClient.get("test-cases", "pi-1")).isEmpty();

    answers.put("/rpc/get_test_cases", new String[] {"500", "{\"message\":\"boom\"}"});
    assertThatThrownBy(() -> registryClient.get("test-cases", "pi-1"))
        .isInstanceOf(RegistryException.class)
        .extracting(e -> ((RegistryException) e).kind())
        .isEqualTo(RegistryException.Kind.UNAVAILABLE);

    answers.put("/rpc/get_test_cases", new String[] {"404", "{\"message\":\"no such function\"}"});
    assertThatThrownBy(() -> registryClient.get("test-cases", "pi-1"))
        .isInstanceOf(RegistryException.class)
        .extracting(e -> ((RegistryException) e).kind())
        .isEqualTo(RegistryException.Kind.UNAVAILABLE);
  }

  @Test
  void refusedValuesAndASubmittedRecordAreTheirOwnKinds() {
    answers.put(
        "/rpc/submit_test_cases",
        new String[] {"400", "{\"message\":\"invalid_row\",\"details\":\"title is required\"}"});
    assertThatThrownBy(
            () ->
                registryClient.submit(
                    "test-cases",
                    "pi-1",
                    "task-1",
                    objectMapper.createObjectNode(),
                    objectMapper.createObjectNode()))
        .isInstanceOf(RegistryException.class)
        .hasMessageContaining("title is required")
        .extracting(e -> ((RegistryException) e).kind())
        .isEqualTo(RegistryException.Kind.INVALID);

    answers.put(
        "/rpc/delete_draft_test_cases", new String[] {"409", "{\"message\":\"submitted\"}"});
    assertThat(registryClient.deleteDraft("test-cases", "pi-1"))
        .isEqualTo(RegistryClient.Deleted.SUBMITTED);
    answers.put(
        "/rpc/delete_draft_test_cases", new String[] {"404", "{\"message\":\"not_found\"}"});
    assertThat(registryClient.deleteDraft("test-cases", "pi-1"))
        .isEqualTo(RegistryClient.Deleted.NONE);
  }

  @Test
  void theCertificateCallsSendTheirArgumentsAndAnswerTheEntry() {
    String entry = "{\"number\":\"EE1\",\"status\":\"valid\"}";
    answers.put("/rpc/verify_certificate", new String[] {"200", entry});
    answers.put("/rpc/get_certificate", new String[] {"200", entry});
    answers.put("/rpc/withdraw_certificate", new String[] {"200", "{\"status\":\"withdrawn\"}"});

    assertThat(registryClient.verifyCertificate("a-token"))
        .contains((ObjectNode) objectMapper.readTree(entry));
    assertThat(registryClient.certificate("pi-1"))
        .contains((ObjectNode) objectMapper.readTree(entry));
    assertThat(registryClient.withdrawCertificate("pi-1", "homer", "Issued in error"))
        .isEqualTo(objectMapper.readTree("{\"status\":\"withdrawn\"}"));

    assertThat(bodies.stream().map(objectMapper::readTree).toList())
        .containsExactly(
            objectMapper.readTree("{\"token\":\"a-token\"}"),
            objectMapper.readTree("{\"case_id\":\"pi-1\"}"),
            objectMapper.readTree(
                "{\"case_id\":\"pi-1\",\"by\":\"homer\",\"reason\":\"Issued in error\"}"));
    assertThat(authorizations).containsOnly("Bearer " + TOKEN);
  }

  @Test
  void aMissingCertificateIsEmptyAndAWithdrawnOneItsOwnKind() {
    String[] notFound = {"404", "{\"message\":\"not_found\"}"};
    answers.put("/rpc/verify_certificate", notFound);
    answers.put("/rpc/get_certificate", notFound);
    answers.put("/rpc/withdraw_certificate", notFound);

    assertThat(registryClient.verifyCertificate("a-token")).isEmpty();
    assertThat(registryClient.certificate("pi-1")).isEmpty();
    assertKind(
        () -> registryClient.withdrawCertificate("pi-1", "homer", "r"),
        RegistryException.Kind.NOT_FOUND);

    answers.put("/rpc/withdraw_certificate", new String[] {"409", "{\"message\":\"withdrawn\"}"});
    assertKind(
        () -> registryClient.withdrawCertificate("pi-1", "homer", "r"),
        RegistryException.Kind.WITHDRAWN);
    answers.put(
        "/rpc/withdraw_certificate", new String[] {"400", "{\"message\":\"invalid_reason\"}"});
    assertKind(
        () -> registryClient.withdrawCertificate("pi-1", "homer", ""),
        RegistryException.Kind.INVALID);
  }

  @Test
  void anUnreachableRegistryIsNotAMissingCertificate() {
    server.stop(0);

    assertKind(
        () -> registryClient.verifyCertificate("a-token"), RegistryException.Kind.UNAVAILABLE);
    assertKind(() -> registryClient.certificate("pi-1"), RegistryException.Kind.UNAVAILABLE);
    assertKind(
        () -> registryClient.withdrawCertificate("pi-1", "homer", "r"),
        RegistryException.Kind.UNAVAILABLE);
  }

  private static void assertKind(ThrowingCallable call, RegistryException.Kind kind) {
    assertThatThrownBy(call)
        .isInstanceOf(RegistryException.class)
        .extracting(e -> ((RegistryException) e).kind())
        .isEqualTo(kind);
  }

  @Test
  void anEntityThatIsNotANameIsRefusedBeforeAnyCall() {
    assertThatThrownBy(() -> registryClient.get("../data", "pi-1"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(authorizations).isEmpty();
  }
}
