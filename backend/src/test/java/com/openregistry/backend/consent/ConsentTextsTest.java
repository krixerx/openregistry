package com.openregistry.backend.consent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.openregistry.backend.RepoPaths;
import com.openregistry.backend.consent.ConsentCatalog.Descriptor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * Every declared co-signing purpose has its wording on the SPA's one consent page ({@code
 * /consent/<purpose>/<token>}): the page's texts per purpose, and a label for each detail and
 * document the descriptor shows. Without them a co-signer would see text keys.
 */
@Tag("pack")
class ConsentTextsTest {

  private static final Path LOCALES = RepoPaths.FRONTEND_LOCALES;
  private static final List<String> REQUIRED =
      List.of(
          "title",
          "intro",
          "consent",
          "partiesHeading",
          "send",
          "sentTitle",
          "sentBody",
          "rejectedBody");

  static List<String> languages() {
    return RepoPaths.languages();
  }

  @ParameterizedTest
  @MethodSource("languages")
  void everyPurposeHasItsTexts(String lang) throws Exception {
    var descriptors = ConsentCatalog.load("classpath*:consent/*.yaml").values();
    if (descriptors.isEmpty()) {
      return;
    }
    Path file = LOCALES.resolve(lang).resolve("consent.json");
    assertTrue(Files.isRegularFile(file), lang + "/consent.json is missing");
    Map<?, ?> texts =
        new Yaml(new SafeConstructor(new LoaderOptions())).load(Files.readString(file));
    for (Descriptor d : descriptors) {
      List<String> keys = new ArrayList<>(REQUIRED);
      d.details().keySet().forEach(name -> keys.add("details." + name));
      d.documents().keySet().forEach(name -> keys.add("documents." + name));
      for (String key : keys) {
        Object node = texts.get(d.purpose());
        for (String part : key.split(java.util.regex.Pattern.quote("."))) {
          node = node instanceof Map<?, ?> m ? m.get(part) : null;
        }
        assertTrue(
            node instanceof String s && !s.isBlank(),
            lang + "/consent.json lacks " + d.purpose() + "." + key);
      }
    }
  }

  @Test
  void noConsentTextsForALanguageNotConfigured() throws Exception {
    List<String> declared = languages();
    List<String> undeclared;
    try (Stream<Path> dirs = Files.list(LOCALES)) {
      undeclared =
          dirs.filter(dir -> Files.isRegularFile(dir.resolve("consent.json")))
              .map(dir -> dir.getFileName().toString())
              .filter(lang -> !declared.contains(lang))
              .sorted()
              .map(lang -> lang + "/consent.json is for a language not in openregistry.languages")
              .toList();
    }
    assertEquals(List.of(), undeclared);
  }
}
