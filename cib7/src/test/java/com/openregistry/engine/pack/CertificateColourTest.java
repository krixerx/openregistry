package com.openregistry.engine.pack;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openregistry.engine.RepoPaths;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * A certificate draws its rosette in the colour the portal and the verification page use for the
 * service's category, in every language it is printed in.
 */
@Tag("pack")
class CertificateColourTest {

  private static final Path TOKENS = Path.of("../frontend/src/styles/tokens.css");
  private static final Pattern TEMPLATE = Pattern.compile("resource=\"(templates/[^\"]+)\"");
  private static final Pattern DOCUMENT = Pattern.compile("documents\\.html\\(\"([a-z0-9-]+)\"");
  private static final Pattern COLOUR =
      Pattern.compile("<@b\\.verification\\b[^>]*?\\bcolour=\"([^\"]*)\"", Pattern.DOTALL);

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
        Map<String, String> certificates = certificates(textsOf(xml));
        assertThat(certificates.isEmpty())
            .as(bpmn + " issues a certificate only together with a document that shows its link")
            .isEqualTo(!xml.contains("/rpc/issue_certificate"));
        certificates.forEach((name, text) -> problems.addAll(problems(name, text, category, css)));
        checked += certificates.size();
      }
    }
    assertThat(problems).isEmpty();
    assertThat(checked).isPositive();
  }

  @Test
  void anotherColourOnEitherSideIsReported() {
    String css = ":root {\n  --cat-travel: #1f6b45;\n  --cat-travel-soft: #e3efe7;\n}";
    String document = "<@b.verification token=t\n  colour=\"#1f6b45\" />";
    assertThat(problems("d", document, "travel", css)).isEmpty();
    assertThat(problems("d", document.replace("1f6b45", "003c7a"), "travel", css)).hasSize(1);
    assertThat(problems("d", document, "travel", css.replace("1f6b45", "1f6b46"))).hasSize(1);
    assertThat(problems("d", document, "business", css)).hasSize(1);
    assertThat(problems("d", "<@b.verification token=t />", "travel", css)).hasSize(1);
  }

  @Test
  void aTranslationWithoutTheVerificationBlockIsReported() {
    String block = "<@b.verification token=t colour=\"#1f6b45\" />";
    Map<String, String> texts =
        certificates(Map.of("card.ftlh", block, "card_es.ftlh", "", "invoice.ftlh", ""));
    assertThat(texts).containsOnlyKeys("card.ftlh", "card_es.ftlh");
    String css = "--cat-travel: #1f6b45;";
    assertThat(problems("card_es.ftlh", texts.get("card_es.ftlh"), "travel", css)).hasSize(1);
  }

  /** Every language of each document that has a verification block in at least one of them. */
  private static Map<String, String> certificates(Map<String, String> texts) {
    Set<String> names = new HashSet<>();
    texts.forEach(
        (file, text) -> {
          if (text.contains("<@b.verification")) {
            names.add(baseName(file));
          }
        });
    Map<String, String> out = new TreeMap<>(texts);
    out.keySet().removeIf(file -> !names.contains(baseName(file)));
    return out;
  }

  private static String baseName(String file) {
    return file.replaceFirst("(_[a-z]{2})?\\.ftlh$", "");
  }

  private static List<String> problems(String name, String document, String category, String css) {
    Matcher token = Pattern.compile("--cat-" + category + ":\\s*(#[0-9a-f]{6});").matcher(css);
    String expected = token.find() ? token.group(1) : "a missing token";
    Matcher colour = COLOUR.matcher(document);
    String actual = colour.find() ? colour.group(1) : "none";
    return expected.equals(actual)
        ? List.of()
        : List.of(name + ": colour " + actual + ", but --cat-" + category + " is " + expected);
  }

  private static Map<String, String> textsOf(String bpmn) throws IOException {
    Map<String, String> documents = new TreeMap<>();
    Matcher template = TEMPLATE.matcher(bpmn);
    while (template.find()) {
      Matcher document =
          DOCUMENT.matcher(Files.readString(RepoPaths.ENGINE.resolve(template.group(1))));
      while (document.find()) {
        String name = document.group(1) + "(_[a-z]{2})?\\.ftlh";
        try (Stream<Path> files = Files.list(RepoPaths.DOCUMENTS.resolve("pdf"))) {
          for (Path file : files.filter(f -> f.getFileName().toString().matches(name)).toList()) {
            documents.put(file.getFileName().toString(), Files.readString(file));
          }
        }
      }
    }
    return documents;
  }
}
