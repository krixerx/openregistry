package com.openregistry.backend.documents;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** The stored documents. */
public interface DocumentRepository extends JpaRepository<Document, String> {

  Optional<Document> findByProcessInstanceIdAndSystemCategory(
      String processInstanceId, String systemCategory);

  Optional<Document> findByProcessInstanceIdAndS3Key(String processInstanceId, String s3Key);

  List<Document> findByProcessInstanceIdOrderByCreatedAtAsc(String processInstanceId);

  List<Document> findByProcessInstanceIdInOrderByCreatedAtDesc(
      Collection<String> processInstanceIds);
}
