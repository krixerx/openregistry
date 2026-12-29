package com.openregistry.documents.storage;

import static org.mockito.Mockito.mock;

import java.util.function.Consumer;
import software.amazon.awssdk.services.s3.S3Client;

/** A mock client whose builder-style calls arrive as whole requests, so a test can check them. */
final class RecordingS3 {

  private RecordingS3() {}

  static S3Client create() {
    return mock(
        S3Client.class,
        call ->
            call.getArguments().length > 0 && call.getArgument(0) instanceof Consumer
                ? call.callRealMethod()
                : null);
  }
}
