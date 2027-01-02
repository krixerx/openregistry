package com.openregistry.documents.records;

import com.openregistry.documents.storage.FileStore;
import com.openregistry.documents.storage.StorageKeys;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.core.exception.SdkException;

/**
 * Files a document once per owner and request key. Not transactional: a violated constraint ends
 * the transaction, and the winner must be read after it.
 */
@Service
public class DocumentFiling {

  private static final Logger LOG = LoggerFactory.getLogger(DocumentFiling.class);

  private final DocumentRepository documentRepository;
  private final FileStore fileStore;

  public DocumentFiling(DocumentRepository documentRepository, FileStore fileStore) {
    this.documentRepository = documentRepository;
    this.fileStore = fileStore;
  }

  public Optional<Document> find(Owner owner, String requestKey) {
    return documentRepository.findByOwnerTypeAndOwnerIdAndRequestKey(
        owner.type(), owner.id(), requestKey);
  }

  /** The file must be stored already. When another request was first, this one's file goes. */
  public Filed file(Document document) {
    try {
      return new Filed(documentRepository.saveAndFlush(document), true);
    } catch (DataIntegrityViolationException e) {
      Document first =
          find(document.getOwner(), document.getRequestKey())
              .orElseThrow(
                  () -> {
                    logUnfiled(document);
                    return e;
                  });
      // Parallel repeats of one upload share a storage key.
      if (!first.getS3Key().equals(document.getS3Key())) {
        discard(document.getS3Key());
      }
      return new Filed(first, false);
    } catch (RuntimeException e) {
      logUnfiled(document);
      throw e;
    }
  }

  /** For a file that is no longer needed; the document is filed, so a failure is only logged. */
  public void discard(String key) {
    try {
      fileStore.delete(key);
    } catch (SdkException e) {
      LOG.warn("Could not delete the unneeded file {}", StorageKeys.uuidOf(key).orElse("?"), e);
    }
  }

  /** The file stays, because a lost connection can hide a record that was saved. */
  private static void logUnfiled(Document document) {
    LOG.warn(
        "Not filed for {} {}; the file {} may stay unused",
        document.getOwner().type(),
        document.getOwner().id(),
        StorageKeys.uuidOf(document.getS3Key()).orElse("?"));
  }

  /** The document of a request, and whether this request made it. */
  public record Filed(Document document, boolean created) {}
}
