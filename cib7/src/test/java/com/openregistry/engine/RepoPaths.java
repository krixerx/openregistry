package com.openregistry.engine;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Where the tests find the service files, from the module folder. A path that does not exist fails
 * the test.
 */
public final class RepoPaths {

  public static final Path ENGINE = existing("src/main/resources");

  public static final Path PROCESSES = existing("src/main/resources/processes");

  public static final Path TEMPLATES = existing("src/main/resources/templates");

  public static final Path DOCUMENTS = existing("src/main/resources/documents");

  public static final Path SPECS = existing("../docs/business/services");

  public static final Path BACKEND = existing("../backend/src/main/resources");

  public static final Path DOCUMENT_SERVICE = existing("../document-service/src/main/resources");

  public static final Path DOMAIN_REGISTRY = existing("../domain-registry/db/migration");

  public static final Path FRONTEND_CONTENT = existing("../frontend/public/content");

  public static final Path KEYCLOAK_USERS =
      existing("../deploy/keycloak/openregistry-users-0.json");

  private RepoPaths() {}

  private static Path existing(String path) {
    Path p = Path.of(path);
    if (!Files.exists(p)) {
      throw new IllegalStateException(p.toAbsolutePath().normalize() + " does not exist");
    }
    return p;
  }
}
