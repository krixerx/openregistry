package com.openregistry.documents.legacy;

import com.openregistry.documents.config.Caller;
import com.openregistry.documents.legacy.LegacyController.ImportRequest;
import com.openregistry.documents.legacy.LegacyController.StoreRequest;
import com.openregistry.documents.records.Document;
import com.openregistry.documents.records.Document.FileInfo;
import com.openregistry.documents.records.DocumentFiling;
import com.openregistry.documents.records.DocumentFiling.Filed;
import com.openregistry.documents.records.DocumentRepository;
import com.openregistry.documents.storage.FileStore;
import com.openregistry.documents.storage.StorageKeys;
import com.openregistry.documents.uploads.UploadRules;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/** Takes over the backend's old records, and the PDFs of cases on old process versions. */
@Service
public class LegacyService {

  private static final Logger LOG = LoggerFactory.getLogger(LegacyService.class);

  private final DocumentRepository documents;
  private final DocumentFiling filing;
  private final FileStore files;
  private final UploadRules rules;

  public LegacyService(
      DocumentRepository documents, DocumentFiling filing, FileStore files, UploadRules rules) {
    this.documents = documents;
    this.filing = filing;
    this.files = files;
    this.rules = rules;
  }

  Filed store(StoreRequest request, Caller caller) {
    rules.requireSystemCategory(request.category());
    byte[] content = rules.decode(request.base64());
    Optional<Document> filed = filing.find(request.owner(), request.category());
    if (filed.isPresent()) {
      return new Filed(filed.get(), false);
    }
    Document document =
        Document.system(
            request.owner(), request.category(), request.filename(), request.contentType(), caller);
    files.put(document.getS3Key(), request.contentType(), content);
    return filing.file(document);
  }

  /** Never changes a record that exists, and never fails because of one. */
  Filed importRecord(ImportRequest request) {
    Optional<Document> known = documents.findById(request.id());
    if (known.isPresent()) {
      return new Filed(known.get(), false);
    }
    String requestKey =
        request.systemCategory() != null
            ? request.systemCategory()
            : StorageKeys.uuidOf(request.s3Key()).orElse(request.id());
    try {
      return new Filed(documents.saveAndFlush(record(request, requestKey)), true);
    } catch (DataIntegrityViolationException e) {
      known = documents.findById(request.id());
      if (known.isPresent()) {
        return new Filed(known.get(), false);
      }
      LOG.warn(
          "Imported document {} of {} {} under its own id: another document has its request key",
          request.id(),
          request.owner().type(),
          request.owner().id());
      return saveUnderOwnId(request);
    }
  }

  /** A parallel repeat may have saved it first. */
  private Filed saveUnderOwnId(ImportRequest request) {
    try {
      return new Filed(documents.saveAndFlush(record(request, request.id())), true);
    } catch (DataIntegrityViolationException e) {
      return new Filed(documents.findById(request.id()).orElseThrow(() -> e), false);
    }
  }

  private static Document record(ImportRequest r, String requestKey) {
    return Document.imported(
        r.id(),
        r.owner(),
        requestKey,
        r.category(),
        new FileInfo(r.filename(), r.contentType(), r.s3Key()),
        r.uploaderUserId(),
        r.createdAt());
  }
}
