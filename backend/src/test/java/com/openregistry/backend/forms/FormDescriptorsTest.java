package com.openregistry.backend.forms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The form descriptors' startup checks: a descriptor that disagrees with the engine is refused. */
class FormDescriptorsTest {

  private static final String POLICY =
      """
      {"processDefinitionKey": "p", "record": "things", "start": ["lang"],
       "forms": {"f": ["note"], "r": ["decision"]}}
      """;

  @TempDir Path dir;

  private Map<String, FormDescriptors.Descriptor> load(String descriptor) throws IOException {
    Files.writeString(dir.resolve("p.yaml"), descriptor);
    Files.writeString(dir.resolve("p-policy.json"), POLICY);
    return FormDescriptors.load(
        new String[] {"file:" + dir.toAbsolutePath() + "/*.yaml"},
        new String[] {"file:" + dir.toAbsolutePath() + "/*-policy.json"});
  }

  @Test
  void aValidDescriptorLoadsWithItsLists() throws IOException {
    FormDescriptors.Descriptor d =
        load("""
                platform: 1
                process: p
                record: things
                start: { engine: [lang] }
                forms:
                  f: { record: [name], identity: [email], engine: [note], reads: [name, email] }
                  r: { engine: [decision], reads: [name] }
                """)
            .get("p");

    assertThat(d.record()).isEqualTo("things");
    assertThat(d.form("f").orElseThrow().recordBacked()).isTrue();
    assertThat(d.form("r").orElseThrow().recordBacked()).isFalse();
    assertThat(d.form("f").orElseThrow().identity()).containsExactly("email");
  }

  @Test
  void aFieldInTwoListsIsRefused() {
    assertThatThrownBy(
            () ->
                load(
                    """
                    platform: 1
                    process: p
                    record: things
                    forms:
                      f: { record: [note], engine: [note] }
                    """))
        .hasMessageContaining("two lists");
  }

  @Test
  void anEngineFieldTheEnginePolicyDoesNotAllowIsRefused() {
    assertThatThrownBy(
            () ->
                load(
                    """
                    platform: 1
                    process: p
                    record: things
                    forms:
                      f: { record: [name], engine: [outcome] }
                    """))
        .hasMessageContaining("not in the engine's policy");
  }

  @Test
  void aStartFieldTheEngineDoesNotAllowIsRefused() {
    assertThatThrownBy(
            () ->
                load(
                    """
                    platform: 1
                    process: p
                    record: things
                    start: { engine: [companyName] }
                    forms:
                      f: { record: [name] }
                    """))
        .hasMessageContaining("start engine field");
  }

  @Test
  void recordFieldsWithoutARecordAreRefused() {
    assertThatThrownBy(
            () ->
                load(
                    """
                    platform: 1
                    process: p
                    forms:
                      f: { record: [name] }
                    """))
        .hasMessageContaining("names no record");
  }

  @Test
  void aRecordNoFormWritesIsRefused() {
    assertThatThrownBy(
            () ->
                load(
                    """
                    platform: 1
                    process: p
                    record: things
                    forms:
                      r: { engine: [decision] }
                    """))
        .hasMessageContaining("written by no form");
  }

  @Test
  void anotherPlatformAndAMalformedNameAreRefused() {
    assertThatThrownBy(() -> load("platform: 2\nprocess: p\nforms: {}\n"))
        .hasMessageContaining("platform must be 1");
    assertThatThrownBy(
            () ->
                load("platform: 1\nprocess: p\nrecord: things\nforms:\n  f: { record: ['a b'] }\n"))
        .hasMessageContaining("malformed");
  }

  /**
   * Each generated descriptor agrees with its service's full form schemas and its case record's
   * data spec: a record field is one the form writes, an identity field one the owner writes, and
   * every record and engine field is declared by its full schema (identity fields are compared with
   * the record instead).
   */
  @org.junit.jupiter.api.Tag("pack")
  @Test
  void everyDescriptorAgreesWithItsSchemasAndDataSpec() throws IOException {
    com.fasterxml.jackson.databind.ObjectMapper json =
        new com.fasterxml.jackson.databind.ObjectMapper();
    Path engine =
        com.openregistry.backend.RepoPaths.SPECS.resolve(
            "../../../cib7/src/main/resources/processes");
    for (FormDescriptors.Descriptor d :
        new FormDescriptors(
                new String[] {"classpath*:forms/*.yaml"},
                new String[] {"classpath*:processes/*/variable-policy.json"})
            .all()
            .values()) {
      Path dataSpec = null;
      try (var specs = Files.walk(com.openregistry.backend.RepoPaths.SPECS)) {
        dataSpec =
            specs
                .filter(f -> f.getFileName().toString().equals(d.record() + ".md"))
                .filter(f -> f.getParent().getFileName().toString().equals("data"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no data spec for " + d.record()));
      }
      String markdown = Files.readString(dataSpec);
      Map<String, String> writtenBy = new java.util.HashMap<>();
      com.openregistry.backend.pack.SpecTables.under(markdown, "Fields")
          .orElseThrow()
          .rows()
          .forEach(
              row ->
                  writtenBy.put(
                      com.openregistry.backend.pack.SpecTables.unquote(row.get("Field")),
                      row.get("Written by").strip()));
      Path service = dataSpec.getParent().getParent();
      for (Map.Entry<String, FormDescriptors.Form> e : d.forms().entrySet()) {
        String id = e.getKey();
        FormDescriptors.Form form = e.getValue();
        for (String field : form.record()) {
          assertThat(writtenBy.get(field))
              .as(id + "." + field + " in " + dataSpec)
              .isEqualTo("form `" + id + "`");
        }
        for (String field : form.identity()) {
          assertThat(writtenBy.get(field)).as(id + "." + field).startsWith("owner ");
        }
        for (String field : form.reads()) {
          assertThat(writtenBy.containsKey(field) || form.engine().contains(field))
              .as(id + " reads " + field)
              .isTrue();
        }
        Path schema =
            engine
                .resolve(service.getFileName().toString())
                .resolve("schemas")
                .resolve(id + ".json");
        if (Files.exists(schema)) {
          // A field may be declared under a condition (if/then), not only in the top properties.
          String text = json.readTree(schema.toFile()).toString();
          for (List<String> list : List.of(form.record(), form.engine())) {
            for (String field : list) {
              assertThat(text).as(schema + " declares " + field).contains("\"" + field + "\":");
            }
          }
        }
      }
    }
  }
}
