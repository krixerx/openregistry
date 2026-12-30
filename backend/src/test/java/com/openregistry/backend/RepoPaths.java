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
 * Where the tests find the service files, from the module folder. A path that does not exist fails
 * the test.
 */
public final class RepoPaths {

  public static final Path RESOURCES = existing("src/main/resources");

  public static final Path SPECS = existing("../docs/business/services");

  public static final Path PROCESSES = existing("../cib7/src/main/resources/processes");

  public static final Path DOCUMENT_CATEGORIES =
      existing("../document-service/src/main/resources/documents.json");

  public static final Path FRONTEND_LOCALES = existing("../frontend/public/content/locales");

  private RepoPaths() {}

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
