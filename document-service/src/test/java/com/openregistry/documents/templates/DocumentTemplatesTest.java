package com.openregistry.documents.templates;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.openregistry.documents.Examples;
import com.openregistry.documents.records.DocumentCategories;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The descriptors fit the Typst files, the portal's languages and the examples. */
class DocumentTemplatesTest {

  private static final Path TYPST = Path.of("../document-renderer/templates/openregistry");
  private static final Path CATALOG = Path.of("../frontend/public/content/catalog.json");
  private static final String VALID =
      """
      platform: 1
      category: generated-approval-pdf
      callers: [engine]
      owners: [case]
      filename:
        en: "x-{a}.pdf"
      """;

  @TempDir Path folder;

  static DocumentTemplates ours() throws IOException {
    return load(Path.of("src/main/resources/documents"));
  }

  private static DocumentTemplates load(Path folder) throws IOException {
    return new DocumentTemplates(
        "file:" + folder.toAbsolutePath().toString().replace('\\', '/') + "/*.yaml",
        new DocumentCategories("classpath*:documents.json"),
        new JsonMapper());
  }

  @Test
  void everyDescriptorHasATypstFileInEachLanguageAndTheOtherWayRound() throws IOException {
    Set<String> described =
        ours().all().stream()
            .flatMap(t -> t.languages().stream().map(t::file))
            .collect(Collectors.toCollection(TreeSet::new));
    try (Stream<Path> files = Files.list(TYPST)) {
      assertThat(
              files
                  .map(f -> f.getFileName().toString().replace(".typ", ""))
                  .filter(f -> !f.startsWith("_")))
          .containsExactlyInAnyOrderElementsOf(described);
    }
  }

  @Test
  void aTypstFileReadsItsOwnData() throws IOException {
    for (DocumentTemplate template : ours().all()) {
      for (String language : template.languages()) {
        assertThat(Files.readString(TYPST.resolve(template.file(language) + ".typ")))
            .contains("json(\"/data/openregistry/" + template.file(language) + ".json\")")
            .contains("lang: \"" + language + "\"");
      }
    }
  }

  @Test
  void everyTemplateExistsInEachLanguageOfThePortal() throws IOException {
    JsonNode languages = new JsonMapper().readTree(Files.readString(CATALOG)).get("languages");
    Set<String> portal = new TreeSet<>();
    languages.forEach(l -> portal.add(l.asString()));
    assertThat(portal).contains("en");
    assertThat(ours().all()).isNotEmpty().allMatch(t -> t.languages().equals(portal));
  }

  @Test
  void everyTemplateHasExamplesAndTheirFileNamesAreFilledIn() throws IOException {
    Set<String> shown = new TreeSet<>();
    for (Examples example : Examples.all()) {
      DocumentTemplate template = ours().find(example.template()).orElseThrow();
      assertThat(template.invalidFields(example.data())).as(example.name()).isEmpty();
      for (String language : template.languages()) {
        assertThat(DocumentTemplate.FIELD.matcher(template.filenames().get(language)).results())
            .allMatch(
                f -> !example.data().at("/" + f.group(1).replace('.', '/')).asString().isBlank());
      }
      shown.add(example.name());
    }
    for (DocumentTemplate template : ours().all()) {
      assertThat(shown).contains(template.name() + ".short", template.name() + ".long");
    }
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      textBlock =
          """
          platform: 1                      | platform: 2                     | platform is not 1
          category: generated-approval-pdf | category: applicant-id-document | no system category
          callers: [engine]                | callers: [anyone]               | invalid
          callers: [engine]                | callers: []                     | callers is no list
          owners: [case]                   | owners: [planet]                | invalid
          owners: [case]                   | html: x                         | unknown key 'html'
          en: "x-{a}.pdf"                  | es: "x.pdf"                     | filename has no en
          en: "x-{a}.pdf"                  | en: "x-{a_b}.pdf"                | has a field that is no name
          en: "x-{a}.pdf"                  | en: "x.html"                    | does not end with .pdf
          owners: [case]                   | 'owners: [case]\nmarks: {colour: red}' | not #rrggbb
          """)
  void aWrongDescriptorStopsTheStart(String valid, String wrong, String message)
      throws IOException {
    assertThat(VALID).contains(valid);
    Files.writeString(folder.resolve("x.schema.json"), "{\"type\": \"object\"}");
    Files.writeString(folder.resolve("x.yaml"), VALID);
    assertThat(load(folder).find("x")).isPresent();

    Files.writeString(folder.resolve("x.yaml"), VALID.replace(valid, wrong.replace("\\n", "\n")));
    assertThatThrownBy(() -> load(folder))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining(message);
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      textBlock =
          """
          false | "certificate"       | "token" | certificate.token needs marks
          true  | "certificate"       |         | marks need a required certificate.token
          true  |                     | "token" | marks need a required certificate.token
          """)
  void aTokenWithoutMarksAndMarksWithoutATokenStopTheStart(
      boolean marks, String required, String requiredToken, String message) throws IOException {
    String schema =
        """
        {"type": "object", "required": [%s], "properties": {"certificate":
          {"type": "object", "required": [%s], "properties": {"token": {"type": "string"}}}}}
        """;
    String descriptor = VALID + (marks ? "marks: {colour: \"#1f6b45\"}\n" : "");
    Files.writeString(folder.resolve("x.yaml"), descriptor);
    Files.writeString(
        folder.resolve("x.schema.json"),
        schema.formatted(
            required == null ? "" : required, requiredToken == null ? "" : requiredToken));
    assertThatThrownBy(() -> load(folder)).hasMessageContaining(message);
  }

  @Test
  void everyObjectOfEverySchemaRefusesUnknownFields() throws IOException {
    int objects = 0;
    try (Stream<Path> files = Files.list(Path.of("src/main/resources/documents"))) {
      for (Path file : files.filter(f -> f.toString().endsWith(".schema.json")).toList()) {
        for (JsonNode type : new JsonMapper().readTree(file).findParents("type")) {
          if ("object".equals(type.path("type").asString(""))) {
            assertThat(type.path("additionalProperties").asBoolean(true)).as("%s", file).isFalse();
            objects++;
          }
        }
      }
    }
    assertThat(objects).isGreaterThan(4);
  }

  /** The verification page draws the rosette in the service's category colour. */
  @ParameterizedTest
  @CsvSource({"vehicle-certificate, travel", "bcard-extract, business"})
  void theMarksHaveTheColourOfTheVerificationPage(String template, String category)
      throws IOException {
    assertThat(Files.readString(Path.of("../frontend/src/styles/tokens.css")))
        .contains(
            "--cat-" + category + ": " + ours().find(template).orElseThrow().markColour() + ";");
  }

  @Test
  void aDescriptorWithoutASchemaStopsTheStart() throws IOException {
    Files.writeString(folder.resolve("x.yaml"), VALID);
    assertThatThrownBy(() -> load(folder)).isInstanceOf(IOException.class);
  }
}
