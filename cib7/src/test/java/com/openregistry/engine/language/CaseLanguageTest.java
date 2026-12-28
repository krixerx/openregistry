package com.openregistry.engine.language;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** How {@code Accept-Language} chooses the language of a case. */
class CaseLanguageTest {

  private static final List<String> EN_ES = List.of("en", "es");

  @ParameterizedTest(name = "[{0}] on [en, es] is {1}")
  @CsvSource(
      delimiter = '|',
      nullValues = "NULL",
      value = {
        "es-CO, en;q=0.5 | es",
        "ar | en",
        "NULL | en",
        "'' | en",
        "'   ' | en",
        "* | en",
        "*, es;q=0.1 | es",
        "es;q=abc | en",
        "not a header ;;; | en",
        "ES-mx | es",
        "fr, es;q=0.8, en;q=0.9 | en",
        "es;q=0, en | en",
        "es;q=0 | en",
        "zh-Hant-TW, es-419 | es"
      })
  void resolvesTheFirstOfferedLanguageIgnoringRegion(String header, String expected) {
    assertEquals(expected, CaseLanguage.resolve(header, EN_ES));
  }

  @ParameterizedTest(name = "[{0}] on [es, en] is {1}")
  @CsvSource(
      delimiter = '|',
      nullValues = "NULL",
      value = {"NULL | es", "* | es", "ar | es", "en-GB | en"})
  void fallsBackToThePacksFirstLanguage(String header, String expected) {
    assertEquals(expected, CaseLanguage.resolve(header, List.of("es", "en")));
  }
}
