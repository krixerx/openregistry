package com.openregistry.documents.records;

import com.fasterxml.jackson.annotation.JsonProperty;

/** What a document can belong to. */
public enum OwnerType {
  @JsonProperty("case")
  CASE("process"),
  @JsonProperty("person")
  PERSON("person"),
  @JsonProperty("company")
  COMPANY("company");

  private final String storageRoot;

  OwnerType(String storageRoot) {
    this.storageRoot = storageRoot;
  }

  public String storageRoot() {
    return storageRoot;
  }
}
