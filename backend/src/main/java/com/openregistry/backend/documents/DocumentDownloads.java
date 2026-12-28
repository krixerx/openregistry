package com.openregistry.backend.documents;

import static com.openregistry.backend.documents.DocumentStorage.safeFilename;

import com.openregistry.backend.storage.S3Properties;
import java.time.Duration;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;

/**
 * Makes the short-lived download URL of a document. The caller must already have checked who may
 * see it.
 */
@Component
public class DocumentDownloads {

  static final Duration GET_TTL = Duration.ofSeconds(60);

  private final S3Presigner presigner;
  private final S3Properties props;

  public DocumentDownloads(S3Presigner presigner, S3Properties props) {
    this.presigner = presigner;
    this.props = props;
  }

  public DownloadUrl mint(Document doc) {
    GetObjectRequest get =
        GetObjectRequest.builder()
            .bucket(props.getBucket())
            .key(doc.getS3Key())
            .responseContentDisposition(
                "attachment; filename=\"" + safeFilename(doc.getFilename()) + "\"")
            .build();
    PresignedGetObjectRequest presigned =
        presigner.presignGetObject(
            GetObjectPresignRequest.builder()
                .signatureDuration(GET_TTL)
                .getObjectRequest(get)
                .build());
    return new DownloadUrl(presigned.url().toString(), GET_TTL.toSeconds());
  }

  public record DownloadUrl(String url, long expiresIn) {}
}
