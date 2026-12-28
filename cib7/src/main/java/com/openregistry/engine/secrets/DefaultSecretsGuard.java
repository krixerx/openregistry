package com.openregistry.engine.secrets;

import java.util.List;
import java.util.Map;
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

  static final Map<String, String> DEV_DEFAULTS =
      Map.of(
          "app.patchbay.api-key", "patchbay-api-key-change-me",
          "app.backend.internal-token", "internal-task-token-change-me",
          "app.backoffice.ingress-token", "backoffice-ingress-token-change-me",
          "app.registry.token", REGISTRY_DEV_TOKEN);

  private final Environment env;

  public DefaultSecretsGuard(Environment env) {
    this.env = env;
  }

  @Override
  public void afterPropertiesSet() {
    List<String> hits =
        DEV_DEFAULTS.entrySet().stream()
            .filter(e -> isDefaultOrBlank(env.getProperty(e.getKey()), e.getValue()))
            .map(Map.Entry::getKey)
            .sorted()
            .toList();
    if (hits.isEmpty()) {
      return;
    }
    boolean enforce =
        env.acceptsProfiles(Profiles.of("prod"))
            || Boolean.parseBoolean(env.getProperty("app.require-real-secrets", "false"));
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
