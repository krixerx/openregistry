package com.openregistry.documents.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/** The service does not start with tokens that cannot tell the callers apart. */
class CallerTokensTest {

  private final ApplicationContextRunner applicationContextRunner =
      new ApplicationContextRunner().withUserConfiguration(Settings.class);

  @Test
  void differentTokensStart() {
    applicationContextRunner
        .withPropertyValues("app.callers.engine-token=a", "app.callers.backend-token=b")
        .run(context -> assertThat(context).hasNotFailed());
  }

  @Test
  void equalTokensDoNot() {
    applicationContextRunner
        .withPropertyValues("app.callers.engine-token=a", "app.callers.backend-token=a")
        .run(context -> assertThat(context).hasFailed());
  }

  @Test
  void anEmptyTokenDoesNot() {
    applicationContextRunner
        .withPropertyValues("app.callers.engine-token=", "app.callers.backend-token=b")
        .run(context -> assertThat(context).hasFailed());
  }

  @Test
  void theirTextHoldsNoSecret() {
    assertThat(new CallerTokens("first", "second").toString()).doesNotContain("first", "second");
  }

  /** Binds the tokens only. */
  @Configuration
  @EnableConfigurationProperties(CallerTokens.class)
  static class Settings {}
}
