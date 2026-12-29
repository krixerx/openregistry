package com.openregistry.documents.storage;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** The storage settings, {@code app.s3}. Browsers must reach {@code publicEndpoint}. */
@ConfigurationProperties(prefix = "app.s3")
public record S3Properties(
    String endpoint,
    String publicEndpoint,
    String bucket,
    String accessKey,
    String secretKey,
    String region,
    long maxBytes,
    List<String> corsAllowedOrigins) {

  /** A record's own text would hold the secret. */
  @Override
  public String toString() {
    return "S3Properties[bucket=" + bucket + "]";
  }
}
