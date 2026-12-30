package com.openregistry.engine.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.openregistry.engine.RepoPaths;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Keeps the files that only cases on earlier process versions use exactly as those cases need them,
 * and unused by today's processes. {@code legacy-cases/files.txt} lists them with their SHA-256.
 */
@Tag("pack")
class LegacyFilesTest {

  private static final Path LIST = Path.of("src/test/resources/legacy-cases/files.txt");
  private static final Pattern RESOURCE = Pattern.compile("resource=\"([^\"]+)\"");
  private static final Pattern DOCUMENT =
      Pattern.compile("documents\\.(text|html)\\(\"([a-z0-9-]+)\"");

  private static Map<String, String> listed() throws IOException {
    Map<String, String> out = new TreeMap<>();
    for (String line : Files.readAllLines(LIST)) {
      out.put(line.substring(66), line.substring(0, 64));
    }
    return out;
  }

  static List<String> problems(Path resources, Map<String, String> listed) throws IOException {
    List<String> problems = new ArrayList<>();
    for (Map.Entry<String, String> legacy : listed.entrySet()) {
      Path file = resources.resolve(legacy.getKey());
      if (!Files.isRegularFile(file)) {
        problems.add(legacy.getKey() + " is gone, but running cases may still need it");
      } else if (!sha256(file).equals(legacy.getValue())) {
        problems.add(legacy.getKey() + " has changed, but running cases still use it");
      }
    }
    Set<String> used = new TreeSet<>();
    for (Path bpmn : files(resources.resolve("processes"), ".bpmn")) {
      Matcher resource = RESOURCE.matcher(Files.readString(bpmn));
      while (resource.find()) {
        used.add(resource.group(1));
        Matcher document = DOCUMENT.matcher(Files.readString(resources.resolve(resource.group(1))));
        while (document.find()) {
          boolean pdf = document.group(1).equals("html");
          used.add(
              "documents/"
                  + (pdf ? "pdf/" : "email/")
                  + document.group(2)
                  + (pdf ? ".ftlh" : ".ftl"));
        }
      }
    }
    for (String file : used) {
      if (listed.containsKey(file)) {
        problems.add(file + " is only for running legacy cases; use a new file name");
      }
    }
    for (Path file : files(resources.resolve("templates"), ".ftl")) {
      String name = name(resources, file);
      if (!used.contains(name) && !listed.containsKey(name)) {
        problems.add(name + " is used by no process and is not listed as legacy");
      }
    }
    for (Path file : files(resources.resolve("documents"), ".ftlh")) {
      String name = name(resources, file);
      if (!listed.containsKey(name)) {
        problems.add(name + " is a PDF in the engine; the document service makes PDFs");
      }
    }
    return problems;
  }

  @Test
  void theLegacyFilesAreUnchangedAndNoProcessUsesThem() throws IOException {
    assertFalse(listed().isEmpty());
    assertEquals(List.of(), problems(RepoPaths.ENGINE, listed()));
  }

  @Test
  void everyMistakeIsNamed(@TempDir Path resources) throws IOException {
    write(resources, "templates/old.json.ftl", "old");
    write(resources, "templates/new.json.ftl", "${documents.text(\"old-mail\", execution)}");
    write(resources, "templates/stray.json.ftl", "x");
    write(resources, "documents/email/old-mail.ftl", "changed");
    write(resources, "documents/pdf/new.ftlh", "x");
    write(resources, "processes/s/s.bpmn", "<x resource=\"templates/new.json.ftl\"/>");
    Map<String, String> listed =
        new TreeMap<>(
            Map.of(
                "templates/old.json.ftl", sha256(resources.resolve("templates/old.json.ftl")),
                "templates/gone.json.ftl", "0",
                "documents/email/old-mail.ftl", "0"));

    assertEquals(
        List.of(
            "documents/email/old-mail.ftl has changed, but running cases still use it",
            "templates/gone.json.ftl is gone, but running cases may still need it",
            "documents/email/old-mail.ftl is only for running legacy cases; use a new file name",
            "templates/stray.json.ftl is used by no process and is not listed as legacy",
            "documents/pdf/new.ftlh is a PDF in the engine; the document service makes PDFs"),
        problems(resources, listed));
  }

  /** Line ends do not count: git may check the files out with either. */
  private static String sha256(Path file) throws IOException {
    try {
      byte[] text = Files.readString(file).replace("\r\n", "\n").getBytes(StandardCharsets.UTF_8);
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  private static String name(Path resources, Path file) {
    return resources.relativize(file).toString().replace('\\', '/');
  }

  private static void write(Path root, String name, String text) throws IOException {
    Files.createDirectories(root.resolve(name).getParent());
    Files.writeString(root.resolve(name), text);
  }

  private static List<Path> files(Path dir, String suffix) throws IOException {
    try (Stream<Path> walk = Files.walk(dir)) {
      return walk.filter(p -> p.toString().endsWith(suffix)).sorted().toList();
    }
  }
}
