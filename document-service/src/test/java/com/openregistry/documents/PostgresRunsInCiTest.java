package com.openregistry.documents;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.testcontainers.DockerClientFactory;

/** {@link PostgresTest} is skipped without Docker, which must not happen unnoticed in CI. */
class PostgresRunsInCiTest {

  @Test
  @EnabledIfEnvironmentVariable(named = "CI", matches = "true")
  void dockerIsAvailable() {
    assertThat(DockerClientFactory.instance().isDockerAvailable()).isTrue();
  }
}
