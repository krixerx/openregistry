package com.openregistry.documents.rendering;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/** What the marks refuse. That the QR code reads back is shown on the finished PDF. */
class DocumentMarksTest {

  @ParameterizedTest
  @NullSource
  @ValueSource(
      strings = {"", "green", "#fff", "#1f6b45 ", "#1f6b4g", "#1f6b45\"/><script>", "#1f6b45\n"})
  void aColourThatIsNotHexIsRefused(String colour) {
    assertThatThrownBy(() -> DocumentMarks.rosette("seed", colour))
        .hasMessage("A rosette's colour is #rrggbb");
  }

  @Test
  void aRosetteHasItsFourRingsInTheGivenColour() {
    assertThat(DocumentMarks.rosette("seed", "#1f6b45"))
        .contains("<circle r=\"99\" fill=\"#1f6b45\"/>")
        .contains(RosettePaths.of("seed"));
  }

  @Test
  void aRefusedAddressIsNotNamedInTheFailure() {
    String tooLong = "https://portal.example/verify/" + "AbCdEfGhIjKlMnOpQrStUv".repeat(200);
    assertThatThrownBy(() -> DocumentMarks.qr(tooLong))
        .hasMessage("The address does not fit in a QR code")
        .hasNoCause();
    assertThatThrownBy(() -> DocumentMarks.qr(" ")).hasMessage("A QR code needs an address");
  }
}
