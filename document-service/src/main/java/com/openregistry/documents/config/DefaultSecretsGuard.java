package com.openregistry.documents.config;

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

  private static final Logger LOG = LoggerFactory.getLogger(DefaultSecretsGuard.class);

  private static final Map<String, String> DEV_DEFAULTS =
      Map.of(
          "app.callers.engine-token", "documents-engine-token-change-me",
          "app.callers.backend-token", "documents-backend-token-change-me",
          "app.s3.secret-key", "cib7admin-secret-change-me",
          "spring.datasource.password", "documents-db-change-me");

  private final Environment environment;

  public DefaultSecretsGuard(Environment environment) {
    this.environment = environment;
  }

  @Override
  public void afterPropertiesSet() {
    List<String> hits =
        DEV_DEFAULTS.entrySet().stream()
            .filter(e -> e.getValue().equals(environment.getProperty(e.getKey())))
            .map(Map.Entry::getKey)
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
    LOG.warn(
        "Dev-default secrets in use for {}: fine for a local demo, never for a real deployment "
            + "(the 'prod' profile or APP_REQUIRE_REAL_SECRETS=true turns this into a startup "
            + "failure).",
        hits);
  }
}
