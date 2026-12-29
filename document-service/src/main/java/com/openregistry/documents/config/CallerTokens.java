package com.openregistry.documents.config;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** The secret of each caller, {@code app.callers}. */
@Validated
@ConfigurationProperties(prefix = "app.callers")
public record CallerTokens(@NotBlank String engineToken, @NotBlank String backendToken) {

  @AssertTrue(message = "the engine and the backend need different tokens")
  boolean isDistinct() {
    return engineToken == null || !engineToken.equals(backendToken);
  }

  /** A record's own text would hold the secrets. */
  @Override
  public String toString() {
    return "CallerTokens[***]";
  }
}
