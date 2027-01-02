package com.openregistry.backend.persons;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.net.ServerSocket;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;

/**
 * Found, not found and failed stay apart, published refusals are passed on, and the key goes only
 * to the person integrations.
 */
class PersonDirectoryTest {

  private static final String KEY = "test-patchbay-key";
  private static final List<Person.Contact> CONTACTS =
      List.of(new Person.Contact("email", "lisa@example.com", "self", null, true));

  private StubPatchbay stubPatchbay;
  private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
  private final Logger logger = (Logger) LoggerFactory.getLogger(PersonDirectory.class);

  @BeforeEach
  void setUp() throws Exception {
    stubPatchbay = new StubPatchbay();
    logs.start();
    logger.addAppender(logs);
  }

  @AfterEach
  void tearDown() {
    logger.detachAppender(logs);
    stubPatchbay.close();
  }

  private PersonDirectory directory(boolean writes) {
    return new PersonDirectory(stubPatchbay.url(), KEY, writes);
  }

  @Test
  void aFoundPersonComesBackWithContactsAndTheKeyIsSent() {
    stubPatchbay.answer("person-find", 200, StubPatchbay.BART);

    Optional<Person> bart = directory(true).find("39001010001");

    assertThat(bart).isPresent();
    assertThat(bart.get().givenName()).isEqualTo("Bart");
    assertThat(bart.get().contacts()).hasSize(2);
    assertThat(stubPatchbay.calls).hasSize(1);
    assertThat(stubPatchbay.calls.get(0).path()).isEqualTo("/api/v1/integrations/person-find");
    assertThat(stubPatchbay.calls.get(0).apiKey()).isEqualTo(KEY);
    assertThat(stubPatchbay.calls.get(0).body()).isEqualTo("{\"personalCode\":\"39001010001\"}");
  }

  @Test
  void theRegistrysNotFoundIsAnEmptyAnswer() {
    stubPatchbay.answer("person-find", 404, StubPatchbay.NOT_FOUND);

    assertThat(directory(true).find("39001010009")).isEmpty();
  }

  @Test
  void patchbaysOwn404IsAFailureNotAMissingPerson() {
    PersonDirectoryException failed =
        catchThrowableOfType(
            PersonDirectoryException.class, () -> directory(true).find("39001010001"));

    assertThat(failed.status()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    assertThat(failed.code()).isEqualTo("person_registry_unavailable");
  }

  @Test
  void aDuplicateIsRefusedWithItsCode() {
    stubPatchbay.answer("person-create", 409, StubPatchbay.EXISTS);

    PersonDirectoryException refused =
        catchThrowableOfType(
            PersonDirectoryException.class,
            () -> directory(true).create("39001010001", "Bart", "Simpson", CONTACTS, "homer"));

    assertThat(refused.status()).isEqualTo(HttpStatus.CONFLICT);
    assertThat(refused.code()).isEqualTo("person_exists");
  }

  @Test
  void aPublishedCodeWithTheWrongStatusIsAFailure() {
    stubPatchbay.answer("person-create", 500, StubPatchbay.EXISTS);

    PersonDirectoryException failed =
        catchThrowableOfType(
            PersonDirectoryException.class,
            () -> directory(true).create("39001010001", "Bart", "Simpson", CONTACTS, "homer"));

    assertThat(failed.code()).isEqualTo("person_registry_unavailable");
  }

  @Test
  void aRefusedKeyAndPatchbaysInputCheckAreFailures() {
    stubPatchbay.answer(
        "person-find",
        401,
        "{\"error\":\"unauthorized\",\"detail\":\"The X-API-Key header does not match\"}");
    stubPatchbay.answer(
        "person-update",
        400,
        "{\"error\":\"bad-request\",\"problems\":[\"actingUser: required\"]}");

    assertThat(
            catchThrowableOfType(
                    PersonDirectoryException.class, () -> directory(true).find("39001010001"))
                .code())
        .isEqualTo("person_registry_unavailable");
    assertThat(
            catchThrowableOfType(
                    PersonDirectoryException.class,
                    () ->
                        directory(true)
                            .update(
                                "e698078e-6cd0-4ae0-804a-19138936165a",
                                "Bart",
                                "Simpson",
                                CONTACTS,
                                "homer"))
                .code())
        .isEqualTo("person_registry_unavailable");
  }

  @Test
  void patchbayDownIsAFailure() throws Exception {
    int closedPort;
    try (ServerSocket socket = new ServerSocket(0)) {
      closedPort = socket.getLocalPort();
    }
    PersonDirectory personDirectory =
        new PersonDirectory("http://127.0.0.1:" + closedPort, KEY, true);

    PersonDirectoryException failed =
        catchThrowableOfType(
            PersonDirectoryException.class, () -> personDirectory.find("39001010001"));

    assertThat(failed.status()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
  }

  @Test
  void withWritesOffCreateAndUpdateAnswerNotSupportedWithoutACall() {
    PersonDirectory personDirectory = directory(false);

    PersonDirectoryException create =
        catchThrowableOfType(
            PersonDirectoryException.class,
            () -> personDirectory.create("39001010001", "Bart", "Simpson", CONTACTS, "homer"));
    PersonDirectoryException update =
        catchThrowableOfType(
            PersonDirectoryException.class,
            () ->
                personDirectory.update(
                    "e698078e-6cd0-4ae0-804a-19138936165a", "Bart", "Simpson", CONTACTS, "homer"));

    assertThat(create.status()).isEqualTo(HttpStatus.NOT_IMPLEMENTED);
    assertThat(create.code()).isEqualTo("not_supported");
    assertThat(update.code()).isEqualTo("not_supported");
    assertThat(stubPatchbay.calls).isEmpty();
  }

  @Test
  void aFailureLogsNeitherTheCodeNorTheBody() {
    stubPatchbay.answer(
        "person-find", 502, "{\"message\":\"upstream\",\"personalCode\":\"39001010001\"}");

    catchThrowableOfType(PersonDirectoryException.class, () -> directory(true).find("39001010001"));

    assertThat(logs.list).isNotEmpty();
    assertThat(logs.list)
        .allSatisfy(
            event -> {
              assertThat(event.getFormattedMessage()).doesNotContain("39001010001");
              assertThat(event.getThrowableProxy()).isNull();
            });
  }

  @Test
  void aRedirectIsNotFollowedSoTheKeyStaysWithPatchbay() {
    stubPatchbay.redirect("person-find", stubPatchbay.url() + "/admin/x");

    PersonDirectoryException failed =
        catchThrowableOfType(
            PersonDirectoryException.class, () -> directory(true).find("39001010001"));

    assertThat(failed.code()).isEqualTo("person_registry_unavailable");
    assertThat(stubPatchbay.calls).hasSize(1);
  }

  @Test
  void aKeyAlreadyOnAnotherRequestIsRemoved() throws Exception {
    PatchbayKeyInterceptor patchbayKeyInterceptor =
        new PatchbayKeyInterceptor("http://patchbay:8080", KEY);
    HttpRequest request =
        new SimpleClientHttpRequestFactory()
            .createRequest(URI.create("http://patchbay:8080/admin/api/contracts"), HttpMethod.GET);
    request.getHeaders().set(PatchbayKeyInterceptor.HEADER, "leaked");
    List<HttpHeaders> sent = new ArrayList<>();

    patchbayKeyInterceptor.intercept(
        request,
        new byte[0],
        (sentRequest, body) -> {
          sent.add(HttpHeaders.copyOf(sentRequest.getHeaders()));
          return null;
        });

    assertThat(sent).hasSize(1);
    assertThat(sent.get(0).containsHeader(PatchbayKeyInterceptor.HEADER)).isFalse();
  }

  @Test
  void theKeyGoesOnlyToThePersonIntegrations() {
    PatchbayKeyInterceptor patchbayKeyInterceptor =
        new PatchbayKeyInterceptor("http://patchbay:8080", KEY);

    assertThat(
            patchbayKeyInterceptor.isPersonIntegration(
                URI.create("http://patchbay:8080/api/v1/integrations/person-find")))
        .isTrue();
    assertThat(
            List.of(
                    "http://patchbay:8080/api/v1/integrations/mail-send",
                    "http://patchbay:8080/api/v1/integrations/person-find/../../../admin/api/x",
                    "http://patchbay:8080/admin/api/contracts",
                    "http://patchbay:8081/api/v1/integrations/person-find",
                    "https://patchbay:8080/api/v1/integrations/person-find",
                    "http://other:8080/api/v1/integrations/person-find",
                    "http://patchbay:8080@other/api/v1/integrations/person-find",
                    "http://patchbay:8080/api/v1/integrations/person-find?x=1",
                    "http://patchbay:8080/api/v1/integrations/person-find%2F..%2Fx")
                .stream()
                .filter(url -> patchbayKeyInterceptor.isPersonIntegration(URI.create(url))))
        .isEmpty();
  }
}
