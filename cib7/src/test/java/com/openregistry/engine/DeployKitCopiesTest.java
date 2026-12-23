package com.openregistry.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** The deploy kit creates the same databases and roles as the root stack. */
class DeployKitCopiesTest {

  @Test
  void theDatabaseSetupIsTheRootStacks() throws IOException {
    assertEquals(scripts(Path.of("../postgres/init")), scripts(Path.of("../deploy/postgres/init")));
  }

  private static Map<String, String> scripts(Path folder) throws IOException {
    Map<String, String> scripts = new TreeMap<>();
    try (Stream<Path> files = Files.list(folder)) {
      for (Path file : files.toList()) {
        scripts.put(file.getFileName().toString(), Files.readString(file).replace("\r\n", "\n"));
      }
    }
    return scripts;
  }
}
