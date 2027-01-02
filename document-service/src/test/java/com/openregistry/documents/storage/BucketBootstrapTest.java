package com.openregistry.documents.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.scheduling.annotation.Scheduled;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadBucketRequest;
import software.amazon.awssdk.services.s3.model.HeadBucketResponse;
import software.amazon.awssdk.services.s3.model.LifecycleRule;
import software.amazon.awssdk.services.s3.model.PutBucketLifecycleConfigurationRequest;

/** The bucket is set up also when storage starts after the service. */
class BucketBootstrapTest {

  @Test
  void theSetupIsRepeatedUntilItSucceedsAndThenStops() throws Exception {
    S3Client s3Client = RecordingS3.create();
    S3Properties props =
        new S3Properties("http://s3", "http://s3", "docs", "k", "s", "r", 1, List.of("http://p"));
    doThrow(SdkClientException.create("not up yet"))
        .doReturn(HeadBucketResponse.builder().build())
        .when(s3Client)
        .headBucket(any(HeadBucketRequest.class));
    BucketBootstrap bucketBootstrap = new BucketBootstrap(s3Client, props);

    bucketBootstrap.bootstrap();
    bucketBootstrap.bootstrap();
    bucketBootstrap.bootstrap();

    ArgumentCaptor<PutBucketLifecycleConfigurationRequest> rules = ArgumentCaptor.captor();
    verify(s3Client, times(1)).putBucketLifecycleConfiguration(rules.capture());
    LifecycleRule rule = rules.getValue().lifecycleConfiguration().rules().getFirst();
    assertThat(rule.filter().prefix()).isEqualTo("pending/");
    assertThat(rule.expiration().days()).isEqualTo(1);
    assertThat(BucketBootstrap.class.getMethod("bootstrap").isAnnotationPresent(Scheduled.class))
        .isTrue();
  }
}
