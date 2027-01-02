package com.openregistry.engine.secrets;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * Warns about dev default secrets, and refuses to start on them in the {@code prod} profile or with
 * {@code APP_REQUIRE_REAL_SECRETS=true}.
 */
@Component
public class DefaultSecretsGuard implements InitializingBean {

  private static final Logger log = LoggerFactory.getLogger(DefaultSecretsGuard.class);

  /** Signed with the dev REGISTRY_JWT_SECRET. */
  static final String REGISTRY_DEV_TOKEN =
      "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJyb2xlIjoicmVnaXN0cnlfZW5naW5lIn0"
          + ".iPPYkF1pfrZCFMY-d4s_jO3nzsLkdgsnmWgMLu5QY4g";

  static final String WEBCLIENT_DEV_KEY =
      "p4TUOTKAYU00fo3ifIvjrwDDMttUAdgrWcVHpy9u/3Bt1+ZKu41MHSJgT3eAdOnL1hTZlUjkJikI"
          + "G4g1BTq1jGcI7d4uOtAJ5/6wdNAHYBMnaRf2neKmbHEzIbiTPdnO9H0IIdZR/ZuMgkS1jsi/2fwG"
          + "aemn";

  static final Map<String, String> DEV_DEFAULTS =
      Map.of(
          "app.patchbay.api-key", "patchbay-api-key-change-me",
          "app.backend.internal-token", "internal-task-token-change-me",
          "app.backoffice.ingress-token", "backoffice-ingress-token-change-me",
          "app.registry.token", REGISTRY_DEV_TOKEN,
          "app.documents.token", "documents-engine-token-change-me",
          "app.links.secret", "link-signing-secret-change-me",
          "plugin.identity.keycloak.clientSecret", "openregistry-backend-secret",
          "spring.security.oauth2.client.registration.keycloak.client-secret",
              "openregistry-webapps-secret",
          "cibseven.webclient.authentication.jwtSecret", WEBCLIENT_DEV_KEY);

  /** Not among the others, because it is blank on the in-memory database. */
  private static final String DB_PASSWORD = "spring.datasource.password";

  private static final String DB_DEV_PASSWORD = "cib7-db-change-me";

  private final Environment environment;

  public DefaultSecretsGuard(Environment environment) {
    this.environment = environment;
  }

  @Override
  public void afterPropertiesSet() {
    List<String> hits =
        Stream.concat(
                DEV_DEFAULTS.entrySet().stream()
                    .filter(
                        e -> isDefaultOrBlank(environment.getProperty(e.getKey()), e.getValue()))
                    .map(Map.Entry::getKey),
                Stream.of(DB_PASSWORD)
                    .filter(k -> DB_DEV_PASSWORD.equals(environment.getProperty(k))))
            .sorted()
            .toList();
    if (hits.isEmpty()) {
      return;
    }
    boolean enforce =
        environment.acceptsProfiles(Profiles.of("prod"))
            || Boolean.parseBoolean(environment.getProperty("app.require-real-secrets", "false"));
    if (enforce) {
      throw new IllegalStateException(
          "Refusing to start: dev-default secrets in effect for "
              + hits
              + ". Set real values via the corresponding environment variables.");
    }
    log.warn(
        "Dev-default secrets in use for {}: fine for a local demo, never for a real deployment "
            + "(the 'prod' profile or APP_REQUIRE_REAL_SECRETS=true turns this into a startup "
            + "failure).",
        hits);
  }

  // Patchbay lets every call through when its key is empty.
  private static boolean isDefaultOrBlank(String value, String devDefault) {
    return value == null || value.isBlank() || devDefault.equals(value);
  }
}
