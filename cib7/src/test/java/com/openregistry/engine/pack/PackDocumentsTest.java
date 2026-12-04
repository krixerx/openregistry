package com.openregistry.engine.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.openregistry.engine.RepoPaths;
import com.openregistry.engine.language.Languages;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Every document exists in each configured language ({@code openregistry.languages}): the base file
 * is English and each other language is a {@code <name>_<lang>} variant, which the {@code
 * documents} bean renders without falling back. A partial may stay one shared file, but once it has
 * a variant it needs all of them. This holds anywhere under {@code documents/}, as the renderer's
 * lookup does.
 */
@Tag("pack")
class PackDocumentsTest {

  private static final Pattern TEMPLATE = Pattern.compile("^(.+)\\.(ftlh?)$");

  private static final Pattern LANGUAGE_SUFFIX = Pattern.compile("^(.+)_([a-z]{2})$");

  @Test
  void everyDocumentExistsInEveryDeclaredLanguage() throws IOException {
    List<String> problems = problems(RepoPaths.DOCUMENTS, Languages.configured().all());
    assertTrue(problems.isEmpty(), String.join("\n", problems));
  }

  /**
   * One line per missing or stray variant, naming the file and the language. A file is a variant
   * when its name ends in {@code _<lang>} for a language the core supports; any other file is a
   * document of its own.
   */
  static List<String> problems(Path documents, List<String> languages) throws IOException {
    List<String> variantLanguages = languages.stream().filter(l -> !l.equals("en")).toList();
    Set<String> files = new TreeSet<>();
    if (Files.isDirectory(documents)) {
      try (Stream<Path> walk = Files.walk(documents)) {
        walk.filter(Files::isRegularFile)
            .map(p -> documents.relativize(p).toString().replace('\\', '/'))
            .filter(name -> TEMPLATE.matcher(fileName(name)).matches())
            .forEach(files::add);
      }
    }
    List<String> problems = new ArrayList<>();
    Set<String> bases = new TreeSet<>();
    for (String file : files) {
      Matcher template = TEMPLATE.matcher(fileName(file));
      template.matches();
      Matcher suffix = LANGUAGE_SUFFIX.matcher(template.group(1));
      if (!suffix.matches() || !Languages.SUPPORTED.contains(suffix.group(2))) {
        bases.add(file);
        continue;
      }
      String language = suffix.group(2);
      String base = directory(file) + suffix.group(1) + "." + template.group(2);
      if (!files.contains(base)) {
        problems.add(
            file
                + " ("
                + language
                + ") has no base file "
                + base
                + "; a document name must not end in _"
                + language);
      } else if (!variantLanguages.contains(language)) {
        problems.add(
            file
                + " is a variant for "
                + language
                + ", which openregistry.languages does not list besides en (declared: "
                + String.join(", ", languages)
                + ")");
      }
    }
    for (String base : bases) {
      Set<String> present =
          variantLanguages.stream()
              .filter(l -> files.contains(variant(base, l)))
              .collect(Collectors.toSet());
      if (fileName(base).startsWith("_") && present.isEmpty()) {
        continue;
      }
      for (String language : variantLanguages) {
        if (!present.contains(language)) {
          problems.add(base + " has no " + language + " variant " + variant(base, language));
        }
      }
    }
    return problems;
  }

  private static String fileName(String path) {
    return path.substring(path.lastIndexOf('/') + 1);
  }

  private static String directory(String path) {
    return path.substring(0, path.lastIndexOf('/') + 1);
  }

  private static String variant(String base, String language) {
    int dot = base.lastIndexOf('.');
    return base.substring(0, dot) + "_" + language + base.substring(dot);
  }

  private static void write(Path root, String... names) throws IOException {
    for (String name : names) {
      Path file = root.resolve(name);
      Files.createDirectories(file.getParent());
      Files.writeString(file, "x");
    }
  }

  @Test
  void aMissingDocumentVariantIsNamedWithItsLanguage(@TempDir Path documents) throws IOException {
    write(documents, "pdf/vehicle-certificate.ftlh", "email/approval.ftl", "email/approval_es.ftl");
    assertEquals(
        List.of("pdf/vehicle-certificate.ftlh has no es variant pdf/vehicle-certificate_es.ftlh"),
        problems(documents, List.of("en", "es")));
  }

  @Test
  void aPartialTranslatedForSomeLanguagesOnlyIsNamed(@TempDir Path documents) throws IOException {
    write(documents, "email/_footer.ftl", "email/_footer_es.ftl", "_brand.ftlh");
    assertEquals(
        List.of("email/_footer.ftl has no ar variant email/_footer_ar.ftl"),
        problems(documents, List.of("en", "ar", "es")));
  }

  @Test
  void aCompleteSetAndSharedPartialsPass(@TempDir Path documents) throws IOException {
    write(
        documents,
        "_brand.ftlh",
        "email/_footer.ftl",
        "pdf/certificate.ftlh",
        "pdf/certificate_es.ftlh",
        "email/approval.ftl",
        "email/approval_es.ftl",
        "email/approval-subject.ftl",
        "email/approval-subject_es.ftl");
    assertEquals(List.of(), problems(documents, List.of("en", "es")));
  }

  @Test
  void aVariantForAnUndeclaredLanguageIsNamed(@TempDir Path documents) throws IOException {
    write(documents, "pdf/certificate.ftlh", "pdf/certificate_es.ftlh", "pdf/certificate_ar.ftlh");
    assertEquals(
        List.of(
            "pdf/certificate_ar.ftlh is a variant for ar, which openregistry.languages does not list"
                + " besides en (declared: en, es)"),
        problems(documents, List.of("en", "es")));
  }

  @Test
  void aVariantWithoutItsBaseFileIsNamed(@TempDir Path documents) throws IOException {
    write(documents, "pdf/certificate_es.ftlh");
    assertEquals(
        List.of(
            "pdf/certificate_es.ftlh (es) has no base file pdf/certificate.ftlh; a document"
                + " name must not end in _es"),
        problems(documents, List.of("en", "es")));
  }

  @Test
  void aDocumentOutsidePdfAndEmailNeedsItsVariantsToo(@TempDir Path documents) throws IOException {
    write(documents, "_brand.ftlh", "shared/letterhead.ftlh");
    assertEquals(
        List.of("shared/letterhead.ftlh has no es variant shared/letterhead_es.ftlh"),
        problems(documents, List.of("en", "es")));
  }

  @Test
  void aNameEndingInAnUnsupportedTwoLetterSuffixIsADocumentOfItsOwn(@TempDir Path documents)
      throws IOException {
    write(documents, "pdf/form_id.ftlh");
    assertEquals(
        List.of("pdf/form_id.ftlh has no es variant pdf/form_id_es.ftlh"),
        problems(documents, List.of("en", "es")));
    write(documents, "pdf/form_id_es.ftlh");
    assertEquals(List.of(), problems(documents, List.of("en", "es")));
  }
}
