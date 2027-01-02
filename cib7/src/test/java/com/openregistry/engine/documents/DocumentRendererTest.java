package com.openregistry.engine.documents;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.openregistry.engine.language.Languages;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.cibseven.bpm.engine.delegate.DelegateExecution;
import org.cibseven.bpm.engine.variable.Variables;
import org.junit.jupiter.api.Test;

/** Which language, variant and brand a document is rendered with. */
class DocumentRendererTest {

  private static DocumentRenderer renderer(List<String> languages) {
    return new DocumentRenderer(
        name -> null, "documents-i18n", "branding-i18n", new Languages(languages));
  }

  private static DelegateExecution caseIn(String language) {
    Map<String, Object> variables = new HashMap<>();
    variables.put("amount", 1234.5);
    variables.put("year", 2019);
    if (language != null) {
      variables.put("caseLanguage", language);
    }
    DelegateExecution execution = mock(DelegateExecution.class);
    when(execution.getProcessInstanceId()).thenReturn("a1b2c3d4-e5f6-7890-abcd-ef1234567890");
    when(execution.getVariables()).thenReturn(Variables.fromMap(variables));
    return execution;
  }

  @Test
  void aSpanishCaseGetsTheSpanishVariantBrandAndLanguageWithUnchangedNumbers() {
    String html = renderer(List.of("en", "es")).text("certificate", caseIn("es"));
    assertTrue(html.contains("<p>Tasa 1234.50 de 2019</p>"), html);
    assertTrue(html.contains("<html lang=\"es\"><title>Certificado</title>"), html);
    assertTrue(html.contains("<p>Portal ES</p>"), html);
  }

  @Test
  void anEnglishCaseOfADeclaringPackGetsTheBaseFile() {
    String html = renderer(List.of("en", "es")).text("certificate", caseIn("en"));
    assertTrue(html.contains("<p>Fee 1234.50 for 2019</p>"), html);
    assertTrue(html.contains("<html lang=\"en\"><title>Certificate</title>"), html);
    assertTrue(html.contains("<p>Portal</p>"), html);
  }

  @Test
  void aMissingVariantFailsNamingTheDocumentAndTheVariant() {
    IllegalStateException refused =
        assertThrows(
            IllegalStateException.class,
            () -> renderer(List.of("en", "es")).text("only-en", caseIn("es")));
    assertEquals(
        "Document email/only-en.ftl has no es variant: email/only-en_es.ftl is missing",
        refused.getMessage());
  }

  @Test
  void aMissingBaseFileFailsAsNotFoundNotAsAMissingVariant() {
    IllegalStateException englishOnly =
        assertThrows(
            IllegalStateException.class,
            () -> renderer(List.of("en")).text("absent", caseIn("es")));
    assertEquals("Document email/absent.ftl not found", englishOnly.getMessage());
    IllegalStateException english =
        assertThrows(
            IllegalStateException.class,
            () -> renderer(List.of("en", "es")).text("absent", caseIn("en")));
    assertEquals("Document email/absent.ftl not found", english.getMessage());
  }

  @Test
  void aCaseWithoutALanguageRendersInTheDefault() {
    assertTrue(
        renderer(List.of("en", "es")).text("certificate", caseIn(null)).contains("Fee 1234.50"));
    String spanishFirst = renderer(List.of("es", "en")).text("certificate", caseIn(null));
    assertTrue(spanishFirst.contains("Tasa 1234.50"), spanishFirst);
    assertTrue(spanishFirst.contains("lang=\"es\""), spanishFirst);
  }

  @Test
  void aLanguageNotConfiguredRendersInTheDefault() {
    String html = renderer(List.of("en", "es")).text("certificate", caseIn("ar"));
    assertTrue(html.contains("Fee 1234.50"), html);
    assertTrue(html.contains("lang=\"en\""), html);
  }

  @Test
  void englishAloneUsesTheBaseFilesAndTheEnglishBrand() {
    String html = renderer(List.of("en")).text("certificate", caseIn("es"));
    assertTrue(html.contains("<p>Fee 1234.50 for 2019</p>"), html);
    assertTrue(html.contains("<html lang=\"en\"><title>Certificate</title>"), html);
    assertTrue(html.contains("<p>Portal</p>"), html);
    assertTrue(renderer(List.of("en")).text("only-en", caseIn("es")).contains("English only"));
  }

  @Test
  void anEmailIncludesTheFooterOfItsLanguage() {
    assertEquals(
        "Su solicitud fue aprobada.\n-- Portal ES, no responda a este correo\n",
        renderer(List.of("en", "es")).text("approval", caseIn("es")).replace("\r\n", "\n"));
    assertEquals(
        "Your application is approved.\n-- Portal\n",
        renderer(List.of("en", "es")).text("approval", caseIn("en")).replace("\r\n", "\n"));
  }

  @Test
  void aSubjectDocumentIsTrimmed() {
    assertEquals(
        "Solicitud aprobada", renderer(List.of("en", "es")).text("approval-subject", caseIn("es")));
    assertEquals(
        "Application approved",
        renderer(List.of("en", "es")).text("approval-subject", caseIn("en")));
  }

  @Test
  void aLineBreakInAnApplicantNameCannotAddAMailHeader() {
    for (String companyName :
        List.of("A\r\nBcc: x@y", "A\nBcc: x@y", "A Bcc: x@y", "A Bcc: x@y", "A\u0085Bcc: x@y")) {
      String subject =
          renderer(List.of("en", "es")).text("company-subject", companyCase(companyName));
      assertEquals("Registration of A Bcc: x@y", subject, companyName);
    }
  }

  @Test
  void aSubjectCollapsesTabsAndRunsOfSpacesToOneSpace() {
    assertEquals(
        "Registration of A B",
        renderer(List.of("en", "es")).text("company-subject", companyCase("\tA \t  B  ")));
  }

  @Test
  void anEmailBodyKeepsItsLineBreaks() {
    assertTrue(
        renderer(List.of("en", "es")).text("approval", caseIn("en")).contains("\n-- Portal"));
  }

  private static DelegateExecution companyCase(String companyName) {
    DelegateExecution execution = caseIn("en");
    when(execution.getVariables())
        .thenReturn(Variables.fromMap(Map.of("caseLanguage", "en", "companyName", companyName)));
    return execution;
  }

  @Test
  void aDocumentReadsTheCaseRecordOnlyWhenItUsesIt() {
    java.util.concurrent.atomic.AtomicInteger reads =
        new java.util.concurrent.atomic.AtomicInteger();
    com.openregistry.engine.records.RecordSource recordSource =
        execution -> {
          reads.incrementAndGet();
          return Map.of("companyName", "Näidis <OÜ>");
        };
    DocumentRenderer documentRenderer =
        new DocumentRenderer(
            name -> "records".equals(name) ? recordSource : null,
            "documents-i18n",
            "branding-i18n",
            new Languages(List.of("en")));

    documentRenderer.text("certificate", caseIn("en"));
    assertTrue(reads.get() == 0, "a document without record fields makes no registry call");

    String html = documentRenderer.text("record-card", caseIn("en"));
    assertTrue(html.contains("<p>Company Näidis <OÜ></p>"), html);
    assertTrue(reads.get() == 1, "one read per render: " + reads.get());
  }
}
