package com.openregistry.backend;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * Where the tests find the service files, relative to this module (Maven runs tests in {@code
 * backend/}). Each path must exist, so a wrong one fails the test instead of leaving it nothing to
 * check.
 */
public final class RepoPaths {

  /** This module's resources: {@code consent/}, {@code payment/}, ... */
  public static final Path RESOURCES = existing("src/main/resources");

  /** The service specs, {@code docs/business/services/<service>/}. */
  public static final Path SPECS = existing("../docs/business/services");

  /** The services' BPMN and DMN, in the engine module. */
  public static final Path PROCESSES = existing("../cib7/src/main/resources/processes");

  /** The SPA's service texts, {@code <lang>/<namespace>.json}. */
  public static final Path FRONTEND_LOCALES = existing("../frontend/public/content/locales");

  private RepoPaths() {}

  /** {@code openregistry.languages} of this module's {@code application.yaml}. */
  public static List<String> languages() {
    try (InputStream in = Files.newInputStream(RESOURCES.resolve("application.yaml"))) {
      Object base =
          new Yaml(new SafeConstructor(new LoaderOptions())).loadAll(in).iterator().next();
      if (base instanceof Map<?, ?> root
          && root.get("openregistry") instanceof Map<?, ?> openregistry
          && openregistry.get("languages") instanceof List<?> list
          && !list.isEmpty()) {
        return list.stream().map(String::valueOf).toList();
      }
      throw new IllegalStateException("application.yaml has no openregistry.languages list");
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  private static Path existing(String path) {
    Path p = Path.of(path);
    if (!Files.exists(p)) {
      throw new IllegalStateException(p.toAbsolutePath().normalize() + " does not exist");
    }
    return p;
  }
}
