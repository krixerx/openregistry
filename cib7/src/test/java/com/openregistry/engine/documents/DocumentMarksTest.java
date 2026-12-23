package com.openregistry.engine.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.openregistry.engine.language.Languages;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.cibseven.bpm.engine.delegate.DelegateExecution;
import org.cibseven.bpm.engine.variable.Variables;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The QR code and rosette in a rendered document: real SVG, readable back to the address, and not
 * replaceable by a case variable.
 */
class DocumentMarksTest {

  private static final String TOKEN = "AbCdEfGhIjKlMnOpQrStUv";
  private static final String CASE_ID = "a1b2c3d4-e5f6-7890-abcd-ef1234567890";

  private static DelegateExecution execution(Map<String, Object> variables) {
    DelegateExecution execution = mock(DelegateExecution.class);
    when(execution.getProcessInstanceId()).thenReturn(CASE_ID);
    when(execution.getVariables()).thenReturn(Variables.fromMap(variables));
    return execution;
  }

  private static String marks(Map<String, Object> variables) {
    return new DocumentRenderer(
            name -> null, "documents-i18n", "branding-i18n", new Languages(List.of("en")))
        .html("marks", execution(variables));
  }

  private static String certificate(String language) {
    return new DocumentRenderer(
            name -> "frontendBaseUrl".equals(name) ? "https://portal.example" : null,
            "documents",
            "branding",
            new Languages(List.of("en", "es", "ar")))
        .html(
            "verification-example",
            execution(
                Map.of(
                    "caseLanguage",
                    language,
                    "certificateToken",
                    TOKEN,
                    "certificateNumber",
                    "EE<A1>",
                    "certificateIssuedOn",
                    "2026-12-23")));
  }

  @Test
  void bothMarksAreSvgElementsNotEscapedText() {
    String html = marks(Map.of("colour", "#1f6b45"));

    assertThat(html).contains("<div><svg class=\"qr\"").contains("<div><svg class=\"rosette\"");
    assertThat(html).doesNotContain("&lt;").doesNotContain("&quot;");
    assertThat(html).contains("<circle r=\"99\" fill=\"#1f6b45\"/>");
  }

  @Test
  void theQrCodeReadsBackToItsAddress() {
    assertThat(QrSvg.decode(marks(Map.of("colour", "#1f6b45"))))
        .isEqualTo("https://portal.example/verify/" + TOKEN);
  }

  @Test
  void aProcessVariableCalledMarksDoesNotReplaceThem() {
    Map<String, Object> variables = new HashMap<>();
    variables.put("colour", "#1f6b45");
    variables.put("marks", Map.of("qr", "forged", "rosette", "forged"));

    String html = marks(variables);

    assertThat(QrSvg.decode(html)).isEqualTo("https://portal.example/verify/" + TOKEN);
    assertThat(html).doesNotContain("forged");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        "green",
        "#fff",
        "#1f6b45 ",
        "#1f6b4g",
        "#1f6b45\"/><script>alert(1)</script>",
        "#1f6b45\n"
      })
  void aColourThatIsNotHexIsRefused(String colour) {
    assertThatThrownBy(() -> marks(Map.of("colour", colour)))
        .hasStackTraceContaining("A rosette's colour is #rrggbb");
  }

  @Test
  void aRefusedAddressIsNotNamedInTheFailure() {
    String tooLong = "https://portal.example/verify/" + TOKEN.repeat(200);

    assertThatThrownBy(() -> new DocumentMarks().qr(tooLong))
        .hasMessage("The address does not fit in a QR code")
        .hasNoCause();
    assertThatThrownBy(() -> new DocumentMarks().qr(" ")).hasMessage("A QR code needs an address");
  }

  @ParameterizedTest
  @CsvSource(
      textBlock =
          """
          en, <html lang="en">, Check this certificate, Issued on
          es, <html lang="es">, Verifique este certificado, Fecha de emisión
          ar, '<html lang="ar" dir="rtl">', التحقق من هذه الشهادة, تاريخ الإصدار
          """)
  void theVerificationBlockRendersInEveryLanguage(
      String language, String root, String heading, String issuedOn) {
    String html = certificate(language);

    assertThat(html).contains(root).contains("<strong>" + heading + "</strong>").contains(issuedOn);
    assertThat(html)
        .contains("<bdi>https://portal.example</bdi>")
        .contains("<bdi class=\"ref\">EE&lt;A1&gt;</bdi>")
        .contains("<bdi>2026-12-23</bdi>")
        .contains("<path d=\"" + RosettePaths.of(CASE_ID).get(0) + "\"/>");
    assertThat(QrSvg.decode(html)).isEqualTo("https://portal.example/verify/" + TOKEN);
  }
}
