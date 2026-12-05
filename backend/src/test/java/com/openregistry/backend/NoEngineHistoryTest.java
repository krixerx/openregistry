package com.openregistry.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.MalformedInputException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * The backend reads no engine history (engine-history-retention spec): the engine keeps it for a
 * day only, so a reader of it would break for every ended case.
 */
class NoEngineHistoryTest {

  private static final Path MAIN = Path.of("src/main");

  @Test
  void noMainSourceCallsTheEngineHistoryApi() throws IOException {
    assertThat(MAIN).isDirectory();
    try (Stream<Path> files = Files.walk(MAIN)) {
      List<Path> offenders =
          files.filter(Files::isRegularFile).filter(NoEngineHistoryTest::mentionsHistory).toList();
      assertThat(offenders).isEmpty();
    }
  }

  private static boolean mentionsHistory(Path file) {
    try {
      return Files.readString(file).contains("/history/");
    } catch (MalformedInputException e) {
      return false;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
