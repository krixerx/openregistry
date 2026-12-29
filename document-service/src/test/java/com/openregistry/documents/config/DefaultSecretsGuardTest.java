package com.openregistry.documents.config;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.env.MockEnvironment;

/** The guard refuses a dev default secret once real ones are required. */
class DefaultSecretsGuardTest {

  @ParameterizedTest
  @CsvSource({
    "app.callers.engine-token, documents-engine-token-change-me",
    "app.callers.backend-token, documents-backend-token-change-me",
    "app.s3.secret-key, cib7admin-secret-change-me",
    "spring.datasource.password, documents-db-change-me",
  })
  void aDevDefaultStopsOnlyADeploymentThatRequiresRealSecrets(String name, String value) {
    MockEnvironment env = new MockEnvironment().withProperty(name, value);
    assertThatCode(new DefaultSecretsGuard(env)::afterPropertiesSet).doesNotThrowAnyException();

    env.setProperty("app.require-real-secrets", "true");
    assertThatThrownBy(new DefaultSecretsGuard(env)::afterPropertiesSet)
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining(name);
  }

  @Test
  void realSecretsPass() {
    MockEnvironment env =
        new MockEnvironment()
            .withProperty("app.require-real-secrets", "true")
            .withProperty("app.callers.engine-token", "a-real-one");
    assertThatCode(new DefaultSecretsGuard(env)::afterPropertiesSet).doesNotThrowAnyException();
  }
}
