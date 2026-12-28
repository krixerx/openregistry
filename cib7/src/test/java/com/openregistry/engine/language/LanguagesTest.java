package com.openregistry.engine.language;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Reads and checks the list of offered languages. */
class LanguagesTest {

  private static List<String> fromYaml(String yaml) {
    return Languages.fromYaml(new ByteArrayInputStream(yaml.getBytes(StandardCharsets.UTF_8)));
  }

  @Test
  void theFirstLanguageIsTheDefaultAndEnglishNeedNotBeFirst() {
    Languages languages = new Languages(List.of("es", "en"));
    assertEquals("es", languages.defaultLanguage());
    assertEquals(List.of("es", "en"), languages.all());
  }

  @Test
  void theConfiguredLanguagesComeFromTheBaseDocumentOfApplicationYaml() {
    String yaml =
        """
        openregistry:
          languages: [en, ar]
        ---
        spring.config.activate.on-profile: postgres
        openregistry:
          languages: [es]
        """;
    assertEquals(List.of("en", "ar"), fromYaml(yaml));
  }

  @Test
  void aMissingOrMalformedKeyIsRefused() {
    for (String yaml :
        List.of("app: {}\n", "openregistry: {}\n", "openregistry:\n  languages: en\n")) {
      IllegalArgumentException refused =
          assertThrows(IllegalArgumentException.class, () -> fromYaml(yaml), yaml);
      assertEquals("openregistry.languages must be a list of language codes", refused.getMessage());
    }
  }

  @Test
  void aListOutsideTheSupportedRulesIsRefused() {
    assertRefused(List.of(), "must list at least one language");
    assertRefused(List.of("en", "de"), "has 'de', which the platform has no texts for");
    assertRefused(List.of("en", "es", "en"), "lists 'en' more than once");
    assertRefused(List.of("es"), "must include en");
  }

  private static void assertRefused(List<String> languages, String reason) {
    IllegalArgumentException refused =
        assertThrows(IllegalArgumentException.class, () -> new Languages(languages));
    assertTrue(refused.getMessage().contains(reason), refused.getMessage());
  }
}
