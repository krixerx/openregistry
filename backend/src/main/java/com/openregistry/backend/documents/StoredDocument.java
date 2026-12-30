package com.openregistry.backend.documents;

import java.time.Instant;

/** The document service's record of one document. */
public record StoredDocument(
    String id,
    Owner owner,
    String category,
    String filename,
    String contentType,
    String uploaderUserId,
    Instant createdAt) {

  private static final String CASE = "case";

  /** Whom it belongs to: a case, a person or a company. */
  public record Owner(String type, String id) {
    static Owner ofCase(String processInstanceId) {
      return new Owner(CASE, processInstanceId);
    }
  }

  /** Null for a document of a person or a company, which no right to a case opens. */
  public String caseId() {
    return owner != null && CASE.equals(owner.type()) ? owner.id() : null;
  }
}
