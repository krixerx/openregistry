package com.openregistry.backend.storage;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.BucketLifecycleConfiguration;
import software.amazon.awssdk.services.s3.model.CORSConfiguration;
import software.amazon.awssdk.services.s3.model.CORSRule;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;
import software.amazon.awssdk.services.s3.model.ExpirationStatus;
import software.amazon.awssdk.services.s3.model.HeadBucketRequest;
import software.amazon.awssdk.services.s3.model.LifecycleExpiration;
import software.amazon.awssdk.services.s3.model.LifecycleRule;
import software.amazon.awssdk.services.s3.model.LifecycleRuleFilter;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;
import software.amazon.awssdk.services.s3.model.PutBucketCorsRequest;
import software.amazon.awssdk.services.s3.model.PutBucketLifecycleConfigurationRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

/**
 * Creates the bucket, its CORS rules and the rule that deletes unused {@code pending/} files after
 * a day. A failure is only logged, because storage may still be starting.
 */
@Component
public class BucketBootstrap {

  private static final Logger LOG = LoggerFactory.getLogger(BucketBootstrap.class);

  private final S3Client s3;
  private final S3Properties props;

  public BucketBootstrap(S3Client s3, S3Properties props) {
    this.s3 = s3;
    this.props = props;
  }

  @EventListener(ApplicationReadyEvent.class)
  public void bootstrap() {
    try {
      ensureBucketExists();
      applyCors();
      applyLifecycle();
      LOG.info(
          "RustFS bucket '{}' ready (CORS allowed origins: {})",
          props.getBucket(),
          props.getCorsAllowedOrigins());
    } catch (Exception e) {
      LOG.error("Failed to bootstrap RustFS bucket '{}': {}", props.getBucket(), e.getMessage(), e);
    }
  }

  private void ensureBucketExists() {
    try {
      s3.headBucket(HeadBucketRequest.builder().bucket(props.getBucket()).build());
    } catch (NoSuchBucketException e) {
      s3.createBucket(CreateBucketRequest.builder().bucket(props.getBucket()).build());
      LOG.info("Created RustFS bucket '{}'", props.getBucket());
    } catch (S3Exception e) {
      // The SDK does not always turn the 404 of RustFS into NoSuchBucketException.
      if (e.statusCode() == 404) {
        s3.createBucket(CreateBucketRequest.builder().bucket(props.getBucket()).build());
        LOG.info("Created RustFS bucket '{}'", props.getBucket());
      } else {
        throw e;
      }
    }
  }

  private void applyCors() {
    CORSRule rule =
        CORSRule.builder()
            .allowedOrigins(props.getCorsAllowedOrigins())
            .allowedMethods("PUT", "GET", "HEAD")
            .allowedHeaders("*")
            .exposeHeaders("ETag")
            .maxAgeSeconds(3600)
            .build();
    s3.putBucketCors(
        PutBucketCorsRequest.builder()
            .bucket(props.getBucket())
            .corsConfiguration(CORSConfiguration.builder().corsRules(rule).build())
            .build());
  }

  private void applyLifecycle() {
    LifecycleRule pendingExpiry =
        LifecycleRule.builder()
            .id("expire-pending-uploads")
            .status(ExpirationStatus.ENABLED)
            .filter(LifecycleRuleFilter.builder().prefix("pending/").build())
            .expiration(LifecycleExpiration.builder().days(1).build())
            .build();
    s3.putBucketLifecycleConfiguration(
        PutBucketLifecycleConfigurationRequest.builder()
            .bucket(props.getBucket())
            .lifecycleConfiguration(
                BucketLifecycleConfiguration.builder().rules(List.of(pendingExpiry)).build())
            .build());
  }
}
