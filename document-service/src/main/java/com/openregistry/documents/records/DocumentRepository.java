package com.openregistry.documents.records;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** The document records. */
public interface DocumentRepository extends JpaRepository<Document, String> {

  Optional<Document> findByOwnerTypeAndOwnerIdAndRequestKey(
      OwnerType ownerType, String ownerId, String requestKey);

  List<Document> findByOwnerTypeAndOwnerIdIn(OwnerType ownerType, Collection<String> ownerIds);
}
