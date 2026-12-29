package com.openregistry.documents.storage;

import java.time.Duration;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/** Keeps the files in RustFS. */
@Component
public class S3FileStore implements FileStore {

  static final Duration UPLOAD_TTL = Duration.ofMinutes(5);
  static final Duration DOWNLOAD_TTL = Duration.ofSeconds(60);

  private final S3Client s3;
  private final S3Presigner presigner;
  private final String bucket;

  public S3FileStore(S3Client s3, S3Presigner presigner, S3Properties props) {
    this.s3 = s3;
    this.presigner = presigner;
    this.bucket = props.bucket();
  }

  @Override
  public void put(String key, String contentType, byte[] content) {
    s3.putObject(
        r ->
            r.bucket(bucket).key(key).contentType(contentType).contentLength((long) content.length),
        RequestBody.fromBytes(content));
  }

  /** A missing bucket is a 404 too, but a failure. */
  @Override
  public boolean copy(String from, String to) {
    try {
      s3.copyObject(
          r -> r.sourceBucket(bucket).sourceKey(from).destinationBucket(bucket).destinationKey(to));
      return true;
    } catch (S3Exception e) {
      boolean noBucket =
          e.awsErrorDetails() != null && "NoSuchBucket".equals(e.awsErrorDetails().errorCode());
      if (e.statusCode() == HttpStatus.NOT_FOUND.value() && !noBucket) {
        return false;
      }
      throw e;
    }
  }

  @Override
  public void delete(String key) {
    s3.deleteObject(r -> r.bucket(bucket).key(key));
  }

  @Override
  public Link uploadLink(String key, String contentType, long size) {
    String url =
        presigner
            .presignPutObject(
                p ->
                    p.signatureDuration(UPLOAD_TTL)
                        .putObjectRequest(
                            r ->
                                r.bucket(bucket)
                                    .key(key)
                                    .contentType(contentType)
                                    .contentLength(size)))
            .url()
            .toString();
    return new Link(url, Map.of("Content-Type", contentType), UPLOAD_TTL);
  }

  @Override
  public Link downloadLink(String key, String filename) {
    String disposition = "attachment; filename=\"" + StorageKeys.safeFilename(filename) + "\"";
    String url =
        presigner
            .presignGetObject(
                p ->
                    p.signatureDuration(DOWNLOAD_TTL)
                        .getObjectRequest(
                            r -> r.bucket(bucket).key(key).responseContentDisposition(disposition)))
            .url()
            .toString();
    return new Link(url, Map.of(), DOWNLOAD_TTL);
  }
}
