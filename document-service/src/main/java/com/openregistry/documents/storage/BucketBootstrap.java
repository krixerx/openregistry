package com.openregistry.documents.storage;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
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
 * a day. Repeated until it succeeds, because storage may still be starting.
 */
@Component
public class BucketBootstrap {

  private static final Logger LOG = LoggerFactory.getLogger(BucketBootstrap.class);

  private final S3Client s3Client;
  private final S3Properties props;
  private volatile boolean done;

  public BucketBootstrap(S3Client s3Client, S3Properties props) {
    this.s3Client = s3Client;
    this.props = props;
  }

  @Scheduled(fixedDelayString = "PT30S")
  public void bootstrap() {
    if (done) {
      return;
    }
    try {
      ensureBucketExists();
      applyCors();
      applyLifecycle();
      done = true;
      LOG.info(
          "RustFS bucket '{}' ready (CORS allowed origins: {})",
          props.bucket(),
          props.corsAllowedOrigins());
    } catch (Exception e) {
      LOG.error(
          "Failed to bootstrap RustFS bucket '{}', trying again: {}",
          props.bucket(),
          e.getMessage(),
          e);
    }
  }

  private void ensureBucketExists() {
    try {
      s3Client.headBucket(HeadBucketRequest.builder().bucket(props.bucket()).build());
    } catch (NoSuchBucketException e) {
      s3Client.createBucket(CreateBucketRequest.builder().bucket(props.bucket()).build());
      LOG.info("Created RustFS bucket '{}'", props.bucket());
    } catch (S3Exception e) {
      // The SDK does not always turn the 404 of RustFS into NoSuchBucketException.
      if (e.statusCode() == 404) {
        s3Client.createBucket(CreateBucketRequest.builder().bucket(props.bucket()).build());
        LOG.info("Created RustFS bucket '{}'", props.bucket());
      } else {
        throw e;
      }
    }
  }

  private void applyCors() {
    CORSRule rule =
        CORSRule.builder()
            .allowedOrigins(props.corsAllowedOrigins())
            .allowedMethods("PUT", "GET", "HEAD")
            .allowedHeaders("*")
            .exposeHeaders("ETag")
            .maxAgeSeconds(3600)
            .build();
    s3Client.putBucketCors(
        PutBucketCorsRequest.builder()
            .bucket(props.bucket())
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
    s3Client.putBucketLifecycleConfiguration(
        PutBucketLifecycleConfigurationRequest.builder()
            .bucket(props.bucket())
            .lifecycleConfiguration(
                BucketLifecycleConfiguration.builder().rules(List.of(pendingExpiry)).build())
            .build());
  }
}
