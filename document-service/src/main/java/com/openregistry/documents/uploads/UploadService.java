package com.openregistry.documents.uploads;

import com.openregistry.documents.config.Caller;
import com.openregistry.documents.errors.Refusal;
import com.openregistry.documents.records.Document;
import com.openregistry.documents.records.DocumentFiling;
import com.openregistry.documents.records.DocumentFiling.Filed;
import com.openregistry.documents.records.Owner;
import com.openregistry.documents.storage.FileStore;
import com.openregistry.documents.storage.StorageKeys;
import com.openregistry.documents.uploads.UploadsController.FileRequest;
import com.openregistry.documents.uploads.UploadsController.LinkRequest;
import com.openregistry.documents.uploads.UploadsController.StageRequest;
import java.util.Optional;
import org.springframework.stereotype.Service;

/**
 * Takes uploads in two steps: a user stages a file under their own name, and a sent form files it
 * under an owner. Storage deletes a staged file after a day.
 */
@Service
public class UploadService {

  private final FileStore files;
  private final DocumentFiling filing;
  private final UploadRules rules;

  public UploadService(FileStore files, DocumentFiling filing, UploadRules rules) {
    this.files = files;
    this.filing = filing;
    this.rules = rules;
  }

  StagedLink link(LinkRequest request) {
    rules.requireContentType(request.contentType());
    rules.requireSize(request.size());
    String key = StorageKeys.pending(request.userId(), request.filename());
    return new StagedLink(key, files.uploadLink(key, request.contentType(), request.size()));
  }

  String stage(StageRequest request) {
    rules.requireContentType(request.contentType());
    rules.requireApplicantCategory(request.category());
    byte[] content = rules.decode(request.base64());
    String key = StorageKeys.pending(request.userId(), request.filename());
    files.put(key, request.contentType(), content);
    return key;
  }

  Filed file(FileRequest request, Caller caller) {
    rules.requireApplicantCategory(request.category());
    rules.requireContentType(request.contentType());
    String pendingKey = request.pendingKey();
    String uploader =
        StorageKeys.uploaderOf(pendingKey)
            .orElseThrow(() -> Refusal.badRequest("pendingKey is not that of a staged upload."));
    Owner owner = request.owner();
    String requestKey = StorageKeys.uuidFor(pendingKey);
    Optional<Document> filed = filing.find(owner, requestKey);
    if (filed.isPresent()) {
      filing.discard(pendingKey);
      return new Filed(filed.get(), false);
    }
    Document document =
        Document.upload(
            owner,
            requestKey,
            request.category(),
            request.filename(),
            request.contentType(),
            uploader,
            caller);
    if (!files.copy(pendingKey, document.getS3Key())) {
      // A parallel repeat may have filed it and removed the staged file since the first look.
      return filing
          .find(owner, requestKey)
          .map(d -> new Filed(d, false))
          .orElseThrow(() -> Refusal.badRequest("No such staged upload. Did the upload finish?"));
    }
    Filed result = filing.file(document);
    filing.discard(pendingKey);
    return result;
  }

  record StagedLink(String pendingKey, FileStore.Link link) {}
}
