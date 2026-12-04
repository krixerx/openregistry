package com.openregistry.engine.language;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.openregistry.engine.RepoPaths;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The engine, the backend and the SPA offer the same languages in the same order: a case started in
 * a language the backend or the SPA lacks would render with text keys, and the first entry is each
 * one's default.
 */
class LanguagesAgreeTest {

  private static final ObjectMapper JSON = new ObjectMapper();

  private static List<String> applicationYaml(Path file) throws IOException {
    try (InputStream in = Files.newInputStream(file)) {
      return Languages.fromYaml(in);
    }
  }

  @Test
  void engineBackendAndCatalogListTheSameLanguages() throws IOException {
    List<String> engine = applicationYaml(RepoPaths.ENGINE.resolve("application.yaml"));
    List<String> backend = applicationYaml(RepoPaths.BACKEND.resolve("application.yaml"));
    List<String> catalog =
        JSON.readerForListOf(String.class)
            .readValue(
                JSON.readTree(RepoPaths.FRONTEND_CONTENT.resolve("catalog.json").toFile())
                    .path("languages"));
    assertFalse(engine.isEmpty(), "cib7 application.yaml lists no languages");
    assertEquals(engine, backend, "backend application.yaml openregistry.languages");
    assertEquals(engine, catalog, "frontend/public/content/catalog.json languages");
  }
}
