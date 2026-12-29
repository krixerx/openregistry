package com.openregistry.documents.records;

import com.openregistry.documents.storage.StorageKeys;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Whom a document belongs to: a process instance id, the person registry's id or a registration
 * code.
 */
@ValidOwner
public record Owner(@NotNull OwnerType type, @NotNull @Size(max = 255) String id) {

  String storageKey(String uuid, String filename) {
    return StorageKeys.key(type.storageRoot(), id, uuid, filename);
  }
}
