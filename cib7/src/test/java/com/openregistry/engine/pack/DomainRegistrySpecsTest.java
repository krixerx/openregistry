package com.openregistry.engine.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.openregistry.engine.RepoPaths;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Compares each registry's data spec ({@code data/<entity>.md}) with its generated file in the
 * domain registry ({@code domain-registry/db/migration/V1.<n>__<entity>.sql}): one file per entity,
 * the API functions its operations name, the grants their access gives, and the seed.
 */
@Tag("pack")
class DomainRegistrySpecsTest {

  private static final Pattern GENERATED = Pattern.compile("V1\\.(\\d+)__([a-z][a-z0-9_-]*)\\.sql");
  private static final Pattern CREATED =
      Pattern.compile("(?m)^CREATE FUNCTION api\\.([a-z][a-z0-9_]*)\\(");
  private static final Pattern GRANT =
      Pattern.compile("GRANT EXECUTE ON FUNCTION\\s+(.*?)\\s+TO\\s+([^;]+);", Pattern.DOTALL);
  private static final Pattern REVOKE =
      Pattern.compile("REVOKE EXECUTE ON FUNCTION\\s+(.*?)\\s+FROM PUBLIC;", Pattern.DOTALL);
  private static final Pattern API_FUNCTION = Pattern.compile("api\\.([a-z][a-z0-9_]*)\\(");
  private static final Pattern INSERT =
      Pattern.compile(
          "INSERT INTO data\\.[a-z0-9_]+ \\(([^)]*)\\) VALUES\\s*(.*?);\\s*$",
          Pattern.DOTALL | Pattern.MULTILINE);

  record Spec(String entity, String markdown) {
    String sqlName() {
      return entity.replace('-', '_');
    }
  }

  private static List<Spec> specs() throws IOException {
    List<Spec> out = new ArrayList<>();
    try (Stream<Path> walk = Files.walk(RepoPaths.SPECS)) {
      for (Path file :
          walk.filter(p -> p.getParent().getFileName().toString().equals("data"))
              .filter(p -> p.toString().endsWith(".md"))
              .sorted()
              .toList()) {
        String markdown = Files.readString(file);
        String entity =
            SpecTables.field(markdown, "Entity")
                .orElseThrow(() -> new AssertionError(file + " has no **Entity:**"));
        out.add(new Spec(entity, markdown));
      }
    }
    return out;
  }

  private static Map<String, Path> generatedFiles() throws IOException {
    Map<String, Path> out = new TreeMap<>();
    try (Stream<Path> list = Files.list(RepoPaths.DOMAIN_REGISTRY)) {
      for (Path file : list.sorted().toList()) {
        Matcher m = GENERATED.matcher(file.getFileName().toString());
        if (m.matches()) {
          Path previous = out.put(m.group(2).replace('_', '-'), file);
          assertEquals(null, previous, "two generated files for " + m.group(2));
        }
      }
    }
    return out;
  }

  @Test
  void everyRegistrySpecHasExactlyOneGeneratedFileAndEveryFileASpec() throws IOException {
    Set<String> specced = new TreeSet<>();
    for (Spec spec : specs()) {
      specced.add(spec.entity());
    }
    assertFalse(specced.isEmpty(), "no data/<entity>.md under " + RepoPaths.SPECS);
    assertEquals(specced, generatedFiles().keySet());
  }

  @Test
  void theFunctionsAndGrantsMatchTheOperations() throws IOException {
    Map<String, Path> files = generatedFiles();
    for (Spec spec : specs()) {
      String sql = Files.readString(files.get(spec.entity()));
      Map<String, String> expected = operations(spec);
      Set<String> created = new TreeSet<>();
      Matcher m = CREATED.matcher(sql);
      while (m.find()) {
        created.add(m.group(1));
      }
      assertEquals(expected.keySet(), created, spec.entity() + ": api functions");

      Set<String> revoked = functionsIn(REVOKE, sql, 1);
      Map<String, Set<String>> granted = grants(sql);
      for (Map.Entry<String, String> op : expected.entrySet()) {
        String fn = op.getKey();
        assertTrue(revoked.contains(fn), spec.entity() + ": " + fn + " not revoked from PUBLIC");
        Set<String> roles =
            switch (op.getValue()) {
              case "public" -> Set.of("registry_anon", "registry_engine");
              case "backend" -> Set.of("registry_backend");
              case "both" -> Set.of("registry_backend", "registry_engine");
              default -> Set.of("registry_engine");
            };
        assertEquals(roles, granted.getOrDefault(fn, Set.of()), spec.entity() + ": " + fn);
      }
      assertEquals(expected.keySet(), granted.keySet(), spec.entity() + ": granted functions");
    }
  }

  @Test
  void theSeedIsTheSpecsSeed() throws IOException {
    Map<String, Path> files = generatedFiles();
    for (Spec spec : specs()) {
      String sql = Files.readString(files.get(spec.entity())).replace("\r\n", "\n");
      List<Map<String, String>> expected =
          SpecTables.under(spec.markdown(), "Seed").map(SpecTables.Table::rows).orElse(List.of());
      Matcher insert = INSERT.matcher(sql);
      if (expected.isEmpty()) {
        assertFalse(insert.find(), spec.entity() + ": seed rows without a Seed table");
        continue;
      }
      assertTrue(insert.find(), spec.entity() + ": no seed INSERT");
      List<String> columns = Stream.of(insert.group(1).split(",")).map(String::strip).toList();
      List<List<String>> tuples = tuples(insert.group(2));
      assertEquals(expected.size(), tuples.size(), spec.entity() + ": seed rows");
      for (int i = 0; i < expected.size(); i++) {
        Map<String, String> want = new TreeMap<>();
        expected.get(i).forEach((k, v) -> want.put(snake(k), SpecTables.unquote(v)));
        Map<String, String> got = new TreeMap<>();
        for (int c = 0; c < columns.size(); c++) {
          got.put(columns.get(c), tuples.get(i).get(c));
        }
        assertEquals(want, got, spec.entity() + ": seed row " + (i + 1));
      }
    }
  }

  /**
   * Function name to access class, from the spec's Operations table; a case record has the six
   * fixed functions instead (docs/service-files.md).
   */
  private static Map<String, String> operations(Spec spec) {
    Map<String, String> out = new LinkedHashMap<>();
    if (isCaseRecord(spec)) {
      String name = spec.sqlName();
      out.put("get_" + name, "both");
      out.put("save_draft_" + name, "backend");
      out.put("submit_" + name, "backend");
      out.put("delete_draft_" + name, "backend");
      out.put("facts_" + name, "internal");
      out.put("update_" + name, "internal");
      return out;
    }
    SpecTables.Table table =
        SpecTables.under(spec.markdown(), "Operations")
            .orElseThrow(() -> new AssertionError(spec.entity() + " has no Operations table"));
    for (Map<String, String> row : table.rows()) {
      String verb = row.get("Operation").strip().split("\\s+")[0].toLowerCase(Locale.ROOT);
      String access = SpecTables.unquote(row.get("Access")).toLowerCase(Locale.ROOT);
      assertTrue(
          Set.of("list", "lookup", "upsert", "increment").contains(verb),
          spec.entity() + ": unknown operation " + verb);
      assertTrue(
          access.equals("internal") || (access.equals("public") && verb.equals("list")),
          spec.entity() + ": " + verb + " may not be " + access);
      out.put(verb + "_" + spec.sqlName(), access);
    }
    return out;
  }

  private static boolean isCaseRecord(Spec spec) {
    return Pattern.compile("(?m)^\\*\\*Kind:\\*\\*\\s*case record\\b")
        .matcher(spec.markdown())
        .find();
  }

  private static Map<String, Set<String>> grants(String sql) {
    Map<String, Set<String>> out = new TreeMap<>();
    Matcher m = GRANT.matcher(sql);
    while (m.find()) {
      Set<String> roles = new TreeSet<>();
      for (String role : m.group(2).split(",")) {
        roles.add(role.strip());
      }
      Matcher fn = API_FUNCTION.matcher(m.group(1));
      while (fn.find()) {
        out.computeIfAbsent(fn.group(1), k -> new TreeSet<>()).addAll(roles);
      }
    }
    return out;
  }

  private static Set<String> functionsIn(Pattern statement, String sql, int group) {
    Set<String> out = new TreeSet<>();
    Matcher m = statement.matcher(sql);
    while (m.find()) {
      Matcher fn = API_FUNCTION.matcher(m.group(group));
      while (fn.find()) {
        out.add(fn.group(1));
      }
    }
    return out;
  }

  /** The values of {@code (a, 'b', ...), (...)}, strings unquoted. */
  private static List<List<String>> tuples(String values) {
    List<List<String>> rows = new ArrayList<>();
    List<String> row = null;
    StringBuilder cell = new StringBuilder();
    boolean quoted = false;
    for (int i = 0; i < values.length(); i++) {
      char ch = values.charAt(i);
      if (quoted) {
        if (ch == '\'' && i + 1 < values.length() && values.charAt(i + 1) == '\'') {
          cell.append('\'');
          i++;
        } else if (ch == '\'') {
          quoted = false;
        } else {
          cell.append(ch);
        }
      } else if (ch == '\'') {
        quoted = true;
      } else if (ch == '(') {
        row = new ArrayList<>();
        cell.setLength(0);
      } else if (ch == ',' && row != null) {
        row.add(cell.toString().strip());
        cell.setLength(0);
      } else if (ch == ')') {
        row.add(cell.toString().strip());
        rows.add(row);
        row = null;
      } else if (row != null) {
        cell.append(ch);
      }
    }
    return rows;
  }

  private static String snake(String camel) {
    return camel.replaceAll("([A-Z])", "_$1").toLowerCase(Locale.ROOT);
  }
}
