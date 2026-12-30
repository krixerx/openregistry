package com.openregistry.engine.secrets;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;

/**
 * The engine refuses to start on a committed outbound dev default once real secrets are required.
 */
class DefaultSecretsGuardTest {

  private static MockEnvironment realSecrets() {
    return new MockEnvironment()
        .withProperty("app.patchbay.api-key", "a-real-generated-api-key")
        .withProperty("app.backend.internal-token", "a-real-generated-internal-token")
        .withProperty("app.registry.token", "a.real.token")
        .withProperty("app.documents.token", "a-real-documents-token")
        .withProperty("app.backoffice.ingress-token", "a-real-ingress-token")
        .withProperty("app.links.secret", "a-real-link-secret")
        .withProperty("plugin.identity.keycloak.clientSecret", "a-real-client-secret")
        .withProperty(
            "spring.security.oauth2.client.registration.keycloak.client-secret",
            "another-real-client-secret")
        .withProperty("cibseven.webclient.authentication.jwtSecret", "a-real-key");
  }

  @ParameterizedTest
  @CsvSource({
    "app.patchbay.api-key, patchbay-api-key-change-me",
    "app.backend.internal-token, internal-task-token-change-me",
    "app.registry.token, " + DefaultSecretsGuard.REGISTRY_DEV_TOKEN,
    "app.documents.token, documents-engine-token-change-me",
    "app.backoffice.ingress-token, backoffice-ingress-token-change-me",
    "app.links.secret, link-signing-secret-change-me",
    "plugin.identity.keycloak.clientSecret, openregistry-backend-secret",
    "spring.security.oauth2.client.registration.keycloak.client-secret, openregistry-webapps-secret",
    "cibseven.webclient.authentication.jwtSecret, " + DefaultSecretsGuard.WEBCLIENT_DEV_KEY,
    "spring.datasource.password, cib7-db-change-me"
  })
  void devDefaultIsRefusedWhenRealSecretsAreRequired(String property, String devDefault) {
    MockEnvironment env =
        realSecrets()
            .withProperty("app.require-real-secrets", "true")
            .withProperty(property, devDefault);
    IllegalStateException refused =
        assertThrows(IllegalStateException.class, new DefaultSecretsGuard(env)::afterPropertiesSet);
    assertTrue(refused.getMessage().startsWith("Refusing to start"), refused.getMessage());
    assertTrue(refused.getMessage().contains(property), refused.getMessage());
  }

  @Test
  void devDefaultIsRefusedUnderTheProdProfile() {
    MockEnvironment env =
        realSecrets().withProperty("app.patchbay.api-key", "patchbay-api-key-change-me");
    env.setActiveProfiles("prod");
    assertThrows(IllegalStateException.class, new DefaultSecretsGuard(env)::afterPropertiesSet);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "app.patchbay.api-key",
        "app.backend.internal-token",
        "app.registry.token",
        "app.documents.token"
      })
  void blankSecretIsRefusedWhenRealSecretsAreRequired(String property) {
    MockEnvironment env =
        realSecrets().withProperty("app.require-real-secrets", "true").withProperty(property, " ");
    assertThrows(IllegalStateException.class, new DefaultSecretsGuard(env)::afterPropertiesSet);
  }

  @Test
  void realSecretsPass() {
    MockEnvironment env = realSecrets().withProperty("app.require-real-secrets", "true");
    assertDoesNotThrow(new DefaultSecretsGuard(env)::afterPropertiesSet);
  }

  @Test
  void devDefaultsOnlyWarnInADemo() {
    MockEnvironment env =
        new MockEnvironment()
            .withProperty("app.patchbay.api-key", "patchbay-api-key-change-me")
            .withProperty("app.backend.internal-token", "internal-task-token-change-me")
            .withProperty("app.registry.token", DefaultSecretsGuard.REGISTRY_DEV_TOKEN);
    assertDoesNotThrow(new DefaultSecretsGuard(env)::afterPropertiesSet);
  }

  @Test
  void theDefaultsAreTheOnesApplicationYamlShips() throws Exception {
    String yaml =
        new String(
            getClass().getResourceAsStream("/application.yaml").readAllBytes(),
            java.nio.charset.StandardCharsets.UTF_8);
    assertTrue(yaml.contains("${PATCHBAY_API_KEY:patchbay-api-key-change-me}"));
    assertTrue(yaml.contains("${INTERNAL_TASK_TOKEN:internal-task-token-change-me}"));
    assertTrue(yaml.contains("${REGISTRY_TOKEN:" + DefaultSecretsGuard.REGISTRY_DEV_TOKEN + "}"));
    assertTrue(yaml.contains("${DOCUMENTS_ENGINE_TOKEN:documents-engine-token-change-me}"));
    assertTrue(yaml.contains(":" + DefaultSecretsGuard.WEBCLIENT_DEV_KEY + "}"));
    assertTrue(yaml.contains("${LINK_SIGNING_SECRET:link-signing-secret-change-me}"));
    assertTrue(yaml.contains("${KEYCLOAK_BACKEND_CLIENT_SECRET:openregistry-backend-secret}"));
    assertTrue(yaml.contains("${KEYCLOAK_WEBAPPS_CLIENT_SECRET:openregistry-webapps-secret}"));
  }

  @Test
  void theDatabaseDefaultIsTheOneTheDeployKitShips() throws Exception {
    String compose =
        java.nio.file.Files.readString(java.nio.file.Path.of("../deploy/docker-compose.yml"));
    assertTrue(compose.contains("${ENGINE_DB_PASSWORD:-cib7-db-change-me}"));
  }
}
