package com.openregistry.documents.records;

import com.openregistry.documents.storage.FileStore;
import java.util.Optional;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * Files a document once per owner and request key. Not transactional: a violated constraint ends
 * the transaction, and the winner must be read after it.
 */
@Service
public class DocumentFiling {

  private final DocumentRepository documents;
  private final FileStore files;

  public DocumentFiling(DocumentRepository documents, FileStore files) {
    this.documents = documents;
    this.files = files;
  }

  public Optional<Document> find(Owner owner, String requestKey) {
    return documents.findByOwnerTypeAndOwnerIdAndRequestKey(owner.type(), owner.id(), requestKey);
  }

  /** The file must be stored already. When another request was first, this one's file goes. */
  public Filed file(Document document) {
    try {
      return new Filed(documents.saveAndFlush(document), true);
    } catch (DataIntegrityViolationException e) {
      Document first = find(document.getOwner(), document.getRequestKey()).orElseThrow(() -> e);
      // Parallel repeats of one upload share a storage key.
      if (!first.getS3Key().equals(document.getS3Key())) {
        files.delete(document.getS3Key());
      }
      return new Filed(first, false);
    }
  }

  /** The document of a request, and whether this request made it. */
  public record Filed(Document document, boolean created) {}
}
