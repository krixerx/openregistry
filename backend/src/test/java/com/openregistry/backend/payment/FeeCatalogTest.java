package com.openregistry.backend.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.openregistry.backend.payment.FeeCatalog.Fee;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/** Which fee descriptors load and which are refused (docs/service-files.md). */
class FeeCatalogTest {

  private static final String HEAD =
      "platform: 4\nprocess: p\nservice: S\nrecipient: R\ncurrency: EUR\n";

  private static Object yaml(String text) {
    return new Yaml(new SafeConstructor(new LoaderOptions())).load(text);
  }

  @Tag("pack")
  @Test
  void everyFeeDescriptorOfThePackLoads() throws Exception {
    Map<String, Fee> fees = FeeCatalog.load("classpath*:payment/*.yaml");
    assertThat(fees).isNotNull();
  }

  @Test
  void tiersPickTheFirstLimitTheValueIsBelow() {
    Fee fee =
        FeeCatalog.parse(
            yaml(
                HEAD
                    + "amount:\n  tiers:\n    variable: price\n    below:\n"
                    + "      - { limit: 10, amount: 1 }\n      - { limit: 20, amount: 2.5 }\n"
                    + "    otherwise: 3\n"));
    assertThat(fee.amount().forValue(9.99)).isEqualByComparingTo("1");
    assertThat(fee.amount().forValue(10)).isEqualByComparingTo("2.5");
    assertThat(fee.amount().forValue(20)).isEqualByComparingTo("3");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "amount: { flat: 265 }\nscript: x\n",
        "amount: { flat: 265 }\ninvoice: 'Not a category'\n",
        "amount: { flat: 265, tiers: { variable: v, below: [{limit: 1, amount: 1}], otherwise: 2 } }\n",
        "amount: { flat: -5 }\n",
        "amount: { flat: 1.005 }\n",
        "amount: { flat: '265' }\n",
        "amount: { tiers: { variable: v, below: [], otherwise: 2 } }\n",
        "amount: { tiers: { variable: v, below: [{limit: 20, amount: 1}, {limit: 10, amount: 2}], otherwise: 3 } }\n",
        "amount: { tiers: { variable: 'a b', below: [{limit: 1, amount: 1}], otherwise: 2 } }\n",
      })
  void aMalformedFeeIsRefused(String amount) {
    assertThrows(IllegalArgumentException.class, () -> FeeCatalog.parse(yaml(HEAD + amount)));
  }

  @Test
  void aVersionNamesTheFeeRuleAndAMalformedOneIsRefused() {
    assertThat(FeeCatalog.parse(yaml(HEAD + "version: '2026-1'\namount: { flat: 1 }\n")).version())
        .isEqualTo("2026-1");
    assertThat(FeeCatalog.parse(yaml(HEAD + "amount: { flat: 1 }\n")).version()).isNull();
    assertThrows(
        IllegalArgumentException.class,
        () -> FeeCatalog.parse(yaml(HEAD + "version: '../x y'\namount: { flat: 1 }\n")));
  }

  @Test
  void theInvoiceNamesADocumentCategoryAndMayBeMissing() {
    assertThat(
            FeeCatalog.parse(yaml(HEAD + "invoice: generated-x\namount: { flat: 1 }\n")).invoice())
        .isEqualTo("generated-x");
    assertThat(FeeCatalog.parse(yaml(HEAD + "amount: { flat: 1 }\n")).invoice()).isNull();
  }

  @Test
  void anotherPlatformOrCurrencyShapeIsRefused() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            FeeCatalog.parse(
                yaml(HEAD.replace("platform: 4", "platform: 3") + "amount: { flat: 1 }\n")));
    assertThrows(
        IllegalArgumentException.class,
        () -> FeeCatalog.parse(yaml(HEAD.replace("EUR", "euro") + "amount: { flat: 1 }\n")));
  }
}
