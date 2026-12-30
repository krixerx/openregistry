package com.openregistry.engine.pack;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openregistry.engine.RepoPaths;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * A certificate's rosette has the colour of its service's category: the document service's template
 * descriptor and the portal's tokens agree.
 */
@Tag("pack")
class CertificateColourTest {

  private static final Path TOKENS = Path.of("../frontend/src/styles/tokens.css");
  private static final Pattern CREATE = Pattern.compile("templates/create-([a-z0-9-]+)\\.json");

  @Test
  void everyCertificateHasItsCategorysColour() throws IOException {
    String css = Files.readString(TOKENS);
    JsonNode services =
        new ObjectMapper()
            .readTree(RepoPaths.FRONTEND_CONTENT.resolve("catalog.json").toFile())
            .path("services");
    List<String> problems = new ArrayList<>();
    int checked = 0;
    try (Stream<Path> walk = Files.walk(RepoPaths.PROCESSES)) {
      for (Path bpmn : walk.filter(p -> p.toString().endsWith(".bpmn")).sorted().toList()) {
        String xml = Files.readString(bpmn);
        Matcher process = Pattern.compile("<bpmn:process id=\"([^\"]+)\"").matcher(xml);
        assertThat(process.find()).as(bpmn.toString()).isTrue();
        String category = services.path(process.group(1)).path("category").asText();
        int certificates = 0;
        Matcher create = CREATE.matcher(xml);
        while (create.find()) {
          Path descriptor =
              RepoPaths.DOCUMENT_SERVICE.resolve("documents/" + create.group(1) + ".yaml");
          Map<?, ?> declared =
              new Yaml(new SafeConstructor(new LoaderOptions())).load(Files.readString(descriptor));
          if ("generated-certificate".equals(declared.get("category"))) {
            certificates++;
            problems.addAll(problems(create.group(1), declared, category, css));
          }
        }
        assertThat(certificates > 0)
            .as(bpmn + " issues a certificate only together with a document that shows its link")
            .isEqualTo(xml.contains("/rpc/issue_certificate"));
        checked += certificates;
      }
    }
    assertThat(problems).isEmpty();
    assertThat(checked).isPositive();
  }

  @Test
  void anotherColourOnEitherSideIsReported() {
    String css = ":root {\n  --cat-travel: #1f6b45;\n  --cat-travel-soft: #e3efe7;\n}";
    Map<String, ?> declared = Map.of("marks", Map.of("colour", "#1f6b45"));
    assertThat(problems("d", declared, "travel", css)).isEmpty();
    assertThat(problems("d", Map.of("marks", Map.of("colour", "#003c7a")), "travel", css))
        .hasSize(1);
    assertThat(problems("d", declared, "travel", css.replace("1f6b45", "1f6b46"))).hasSize(1);
    assertThat(problems("d", declared, "business", css)).hasSize(1);
    assertThat(problems("d", Map.of(), "travel", css)).hasSize(1);
  }

  private static List<String> problems(
      String name, Map<?, ?> declared, String category, String css) {
    Matcher token = Pattern.compile("--cat-" + category + ":\\s*(#[0-9a-f]{6});").matcher(css);
    String expected = token.find() ? token.group(1) : "a missing token";
    String actual =
        declared.get("marks") instanceof Map<?, ?> marks
            ? String.valueOf(marks.get("colour"))
            : "none";
    return expected.equals(actual)
        ? List.of()
        : List.of(name + ": colour " + actual + ", but --cat-" + category + " is " + expected);
  }
}
