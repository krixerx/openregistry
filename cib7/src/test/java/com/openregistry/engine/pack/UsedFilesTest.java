package com.openregistry.engine.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.openregistry.engine.RepoPaths;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The engine holds no template that no process uses, and no PDF template. */
@Tag("pack")
class UsedFilesTest {

  private static final Pattern RESOURCE = Pattern.compile("resource=\"([^\"]+)\"");
  private static final Pattern DOCUMENT = Pattern.compile("documents\\.text\\(\"([a-z0-9-]+)\"");

  static List<String> problems(Path resources) throws IOException {
    Set<String> used = new TreeSet<>();
    for (Path bpmn : files(resources.resolve("processes"), ".bpmn")) {
      Matcher resource = RESOURCE.matcher(Files.readString(bpmn));
      while (resource.find()) {
        used.add(resource.group(1));
        Matcher document = DOCUMENT.matcher(Files.readString(resources.resolve(resource.group(1))));
        while (document.find()) {
          used.add("documents/email/" + document.group(1) + ".ftl");
        }
      }
    }
    List<String> problems = new ArrayList<>();
    for (String folder : List.of("templates", "documents/email")) {
      for (Path file : files(resources.resolve(folder), ".ftl")) {
        String name = name(resources, file);
        boolean partial = file.getFileName().toString().startsWith("_");
        if (!partial && !used.contains(name.replaceFirst("_[a-z]{2}\\.ftl$", ".ftl"))) {
          problems.add(name + " is used by no process");
        }
      }
    }
    for (Path file : files(resources.resolve("documents"), ".ftlh")) {
      problems.add(
          name(resources, file) + " is a PDF in the engine; the document service makes PDFs");
    }
    return problems;
  }

  @Test
  void everyTemplateIsUsedAndNoneIsAPdf() throws IOException {
    assertEquals(List.of(), problems(RepoPaths.ENGINE));
  }

  @Test
  void everyMistakeIsNamed(@TempDir Path resources) throws IOException {
    write(resources, "templates/mail.json.ftl", "${documents.text(\"mail\", execution)}");
    write(resources, "templates/stray.json.ftl", "x");
    write(resources, "documents/email/_footer.ftl", "x");
    write(resources, "documents/email/mail.ftl", "x");
    write(resources, "documents/email/mail_es.ftl", "x");
    write(resources, "documents/email/stray_es.ftl", "x");
    write(resources, "documents/pdf/new.ftlh", "x");
    write(resources, "processes/s/s.bpmn", "<x resource=\"templates/mail.json.ftl\"/>");

    assertEquals(
        List.of(
            "templates/stray.json.ftl is used by no process",
            "documents/email/stray_es.ftl is used by no process",
            "documents/pdf/new.ftlh is a PDF in the engine; the document service makes PDFs"),
        problems(resources));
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
