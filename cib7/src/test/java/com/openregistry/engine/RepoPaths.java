package com.openregistry.engine;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Where the tests find the service files, relative to this module (Maven runs tests in {@code
 * cib7/}). Each path must exist, so a wrong one fails the test instead of leaving it nothing to
 * check.
 */
public final class RepoPaths {

  /** This module's resources: {@code processes/}, {@code templates/}, {@code documents/}. */
  public static final Path ENGINE = existing("src/main/resources");

  public static final Path PROCESSES = existing("src/main/resources/processes");

  public static final Path TEMPLATES = existing("src/main/resources/templates");

  public static final Path DOCUMENTS = existing("src/main/resources/documents");

  /** The service specs, {@code docs/business/services/<service>/}. */
  public static final Path SPECS = existing("../docs/business/services");

  /** The backend's resources: {@code consent/}, {@code payment/}, {@code documents.json}. */
  public static final Path BACKEND = existing("../backend/src/main/resources");

  /** The domain registry's baseline: {@code V1__baseline.sql} and one generated file per entity. */
  public static final Path DOMAIN_REGISTRY = existing("../domain-registry/db/migration");

  /** The SPA's service content: {@code catalog.json} and {@code locales/}. */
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
