package com.openregistry.backend.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.security.oauth2.client.endpoint.OAuth2ClientCredentialsGrantRequest;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;

/** The token request of the engine client, answered at the wire. */
class EngineClientConfigTest {

  @Test
  void aTokenIsReadFromTheAnswer() throws Exception {
    AtomicReference<String> form = new AtomicReference<>();
    HttpServer keycloak =
        HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    keycloak.createContext(
        "/token",
        exchange -> {
          form.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
          byte[] answer =
              "{\"access_token\":\"abc\",\"token_type\":\"Bearer\",\"expires_in\":60}"
                  .getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(200, answer.length);
          exchange.getResponseBody().write(answer);
          exchange.close();
        });
    keycloak.start();
    try {
      var response =
          EngineClientConfig.tokenClient(Duration.ofSeconds(5))
              .getTokenResponse(request(keycloak.getAddress().getPort()));

      assertThat(response.getAccessToken().getTokenValue()).isEqualTo("abc");
      assertThat(form.get()).contains("grant_type=client_credentials");
    } finally {
      keycloak.stop(0);
    }
  }

  @Test
  @Timeout(10)
  void aKeycloakThatDoesNotAnswerIsGivenUp() throws Exception {
    try (ServerSocket silent = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
      assertThatThrownBy(
              () ->
                  EngineClientConfig.tokenClient(Duration.ofMillis(300))
                      .getTokenResponse(request(silent.getLocalPort())))
          .hasRootCauseInstanceOf(HttpTimeoutException.class);
    }
  }

  private static OAuth2ClientCredentialsGrantRequest request(int port) {
    return new OAuth2ClientCredentialsGrantRequest(
        ClientRegistration.withRegistrationId("engine")
            .clientId("client")
            .clientSecret("secret")
            .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
            .tokenUri(
                "http://"
                    + InetAddress.getLoopbackAddress().getHostAddress()
                    + ":"
                    + port
                    + "/token")
            .build());
  }
}
