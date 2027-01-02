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

  private final DocumentRepository documentRepository;
  private final FileStore fileStore;

  public DocumentService(DocumentRepository documentRepository, FileStore fileStore) {
    this.documentRepository = documentRepository;
    this.fileStore = fileStore;
  }

  public Document get(String id) {
    return documentRepository.findById(id).orElseThrow(Refusal::notFound);
  }

  public List<Document> search(List<Owner> owners) {
    Map<OwnerType, Set<String>> ids = new EnumMap<>(OwnerType.class);
    owners.forEach(o -> ids.computeIfAbsent(o.type(), t -> new TreeSet<>()).add(o.id()));
    return ids.entrySet().stream()
        .flatMap(
            e -> documentRepository.findByOwnerTypeAndOwnerIdIn(e.getKey(), e.getValue()).stream())
        .sorted(OLDEST_FIRST)
        .toList();
  }

  public FileStore.Link downloadLink(String id) {
    Document document = get(id);
    return fileStore.downloadLink(document.getS3Key(), document.getFilename());
  }
}
