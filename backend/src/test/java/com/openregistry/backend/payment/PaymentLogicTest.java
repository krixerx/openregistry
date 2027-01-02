package com.openregistry.backend.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.openregistry.backend.engine.EngineClient;
import com.openregistry.backend.engine.EngineClient.ProcessInstanceRef;
import org.junit.jupiter.api.Test;

/**
 * How a formatted amount is read and which fee tier applies. Two known limits are pinned: a decimal
 * comma and a no-break space are read wrongly.
 */
class PaymentLogicTest {

  private static final String PI = "pi-pay-1";

  @Test
  void numbersPassThrough() {
    assertThat(FeeSchedule.parseAmount(42)).isEqualTo(42.0);
    assertThat(FeeSchedule.parseAmount(38000.5)).isEqualTo(38000.5);
  }

  @Test
  void plainDecimalStringParses() {
    assertThat(FeeSchedule.parseAmount("12.34")).isEqualTo(12.34);
  }

  @Test
  void commaThousandsAreStripped() {
    assertThat(FeeSchedule.parseAmount("38,000")).isEqualTo(38000.0);
    assertThat(FeeSchedule.parseAmount("1,234,567")).isEqualTo(1234567.0);
  }

  @Test
  void regularSpacesAreStripped() {
    assertThat(FeeSchedule.parseAmount(" 1 000 ")).isEqualTo(1000.0);
  }

  @Test
  void currencySymbolsAreStripped() {
    assertThat(FeeSchedule.parseAmount("€150")).isEqualTo(150.0);
    assertThat(FeeSchedule.parseAmount("$25.50")).isEqualTo(25.5);
  }

  @Test
  void europeanDecimalCommaIsDestroyedNotConverted() {
    // Not what one would want: the comma is dropped, so the cents join the whole number.
    assertThat(FeeSchedule.parseAmount("1 234,56")).isEqualTo(123456.0);
  }

  @Test
  void nonBreakingSpaceIsNotStrippedAndFallsBackToZero() {
    // Not what one would want: a no-break space is not removed, so the amount becomes 0.
    assertThat(FeeSchedule.parseAmount("1\u00A0234")).isEqualTo(0.0);
  }

  @Test
  void unparseableInputsFallBackToZero() {
    assertThat(FeeSchedule.parseAmount("abc")).isEqualTo(0.0);
    assertThat(FeeSchedule.parseAmount("")).isEqualTo(0.0);
    assertThat(FeeSchedule.parseAmount(null)).isEqualTo(0.0);
    assertThat(FeeSchedule.parseAmount(Boolean.TRUE)).isEqualTo(0.0);
  }

  private final EngineClient engineClient = mock(EngineClient.class);
  private final FeeSchedule feeSchedule = new FeeSchedule(engineClient, referencePackFees());

  private static FeeCatalog referencePackFees() {
    try {
      return new FeeCatalog(new String[] {"classpath*:payment/*.yaml"});
    } catch (java.io.IOException e) {
      throw new java.io.UncheckedIOException(e);
    }
  }

  // What the services charge is tested by FeeExamplesTest.

  @Test
  void unknownDefinitionKeyHasNoCharge() {
    assertThat(feeSchedule.chargeFor(new ProcessInstanceRef(PI, "someOtherProcess"))).isEmpty();
  }
}
