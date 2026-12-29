package com.openregistry.documents.records;

import com.openregistry.documents.errors.Refusal;
import com.openregistry.documents.storage.FileStore;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Reads records and makes download links. Whether a user may see one is the backend's decision. */
@Service
@Transactional(readOnly = true)
public class DocumentService {

  private static final Comparator<Document> OLDEST_FIRST =
      Comparator.comparing(Document::getCreatedAt).thenComparing(Document::getId);

  private final DocumentRepository documents;
  private final FileStore files;

  public DocumentService(DocumentRepository documents, FileStore files) {
    this.documents = documents;
    this.files = files;
  }

  public Document get(String id) {
    return documents.findById(id).orElseThrow(Refusal::notFound);
  }

  public List<Document> search(List<Owner> owners) {
    Map<OwnerType, Set<String>> ids = new EnumMap<>(OwnerType.class);
    owners.forEach(o -> ids.computeIfAbsent(o.type(), t -> new TreeSet<>()).add(o.id()));
    return ids.entrySet().stream()
        .flatMap(e -> documents.findByOwnerTypeAndOwnerIdIn(e.getKey(), e.getValue()).stream())
        .sorted(OLDEST_FIRST)
        .toList();
  }

  public FileStore.Link downloadLink(String id) {
    Document document = get(id);
    return files.downloadLink(document.getS3Key(), document.getFilename());
  }
}
