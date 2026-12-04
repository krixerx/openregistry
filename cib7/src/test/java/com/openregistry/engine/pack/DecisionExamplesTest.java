package com.openregistry.engine.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openregistry.engine.RepoPaths;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.cibseven.bpm.dmn.engine.DmnDecision;
import org.cibseven.bpm.dmn.engine.DmnDecisionResult;
import org.cibseven.bpm.dmn.engine.DmnEngine;
import org.cibseven.bpm.dmn.engine.DmnEngineConfiguration;
import org.cibseven.bpm.engine.variable.VariableMap;
import org.cibseven.bpm.engine.variable.Variables;
import org.cibseven.bpm.model.dmn.Dmn;
import org.cibseven.bpm.model.dmn.DmnModelInstance;
import org.cibseven.bpm.model.dmn.instance.LiteralExpression;
import org.cibseven.bpm.model.xml.instance.ModelElementInstance;
import org.cibseven.spin.Spin;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Runs every decision spec's examples against the pack's DMN (docs/service-files.md, "Service
 * examples"): a decision's expected behaviour is pack data, so it travels with the pack and holds
 * for any pack.
 *
 * <p>A spec {@code decisions/<id>.md} names its {@code **Decision id:**} and {@code **Output
 * variable:**} and has an {@code ## Examples} table: one column per input variable, one for the
 * output, values as JSON literals in backticks ({@code `30`}, {@code `3000.0`}, {@code "citizen"},
 * {@code null}). An {@code ## Examples without `<rule id>`} table is evaluated with that rule
 * removed, for a rule that switches the real policy off (a demo rule). Each row must match exactly
 * one rule.
 *
 * <p>A literal decision (platform API 3.2, {@code **Kind:** `literal`}) is one FEEL expression; its
 * spec's {@code ## Expression} {@code feel} block must equal the DMN's text, and each example row
 * is evaluated with {@code evaluateDecision}. A cell may also be a JSON list or object, passed as a
 * Spin JSON value as the engine stores the forms' Json variables.
 */
@Tag("pack")
class DecisionExamplesTest {

  private static final Path ENGINE = RepoPaths.ENGINE;
  private static final Path SPECS = RepoPaths.SPECS;
  private static final String WITHOUT = "Examples without ";

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final DmnEngine DMN =
      DmnEngineConfiguration.createDefaultDmnEngineConfiguration().buildEngine();

  @Test
  void everyDecisionBehavesAsItsSpecsExamplesSay() throws IOException {
    List<String> problems = new ArrayList<>();
    int checked = check(SPECS, ENGINE, problems);
    assertEquals(List.of(), problems);
    assertTrue(checked > 0 || decisionSpecs(SPECS).isEmpty(), "no decision examples ran");
  }

  /**
   * The literal-decision path on a fixture (src/test/resources/literal-decisions): a FEEL list
   * filter over a Spin JSON list and date arithmetic pass, and a wrong expectation, a spec whose
   * expression differs from the DMN, or a table decision declared literal are each reported.
   */
  @Test
  void literalDecisionsAreEvaluatedAndCheckedAgainstTheirSpec() throws Exception {
    Path fixture = Path.of(DecisionExamplesTest.class.getResource("/literal-decisions").toURI());
    List<String> problems = new ArrayList<>();
    assertEquals(5, check(fixture.resolve("docs"), fixture.resolve("engine"), problems));
    assertEquals(List.of(), problems);

    Path broken = Files.createTempDirectory("literal-decisions");
    Path decisions = Files.createDirectories(broken.resolve("docs/fixture/decisions"));
    Path processes = Files.createDirectories(broken.resolve("engine/processes/fixture"));
    Files.copy(
        fixture.resolve("engine/processes/fixture/fixture-literals.dmn"),
        processes.resolve("fixture-literals.dmn"));
    String spec =
        Files.readString(fixture.resolve("docs/fixture/decisions/girls-count.md"))
            .replace("\r\n", "\n");
    Files.writeString(
        decisions.resolve("girls-count.md"), spec.replace("| `[]` | `0` |", "| `[]` | `1` |"));
    Files.writeString(
        decisions.resolve("due-by.md"),
        Files.readString(fixture.resolve("docs/fixture/decisions/due-by.md"))
            .replace("\r\n", "\n")
            .replace("PT72H\"))\n```", "PT48H\"))\n```"));
    problems.clear();
    check(broken.resolve("docs"), broken.resolve("engine"), problems);
    assertEquals(2, problems.size(), problems.toString());
    assertTrue(problems.get(0).contains("expression differs from the DMN"), problems.toString());
    assertTrue(problems.get(1).contains("0, expected 1"), problems.toString());
  }

  /** Runs every decision spec under {@code specs} against the DMN under {@code engine}. */
  static int check(Path specs, Path engine, List<String> problems) throws IOException {
    int checked = 0;
    for (Path spec : decisionSpecs(specs)) {
      String service = spec.getParent().getParent().getFileName().toString();
      String at = service + "/decisions/" + spec.getFileName();
      String md = Files.readString(spec);
      String decisionId = SpecTables.field(md, "Decision id").orElse(null);
      String output = SpecTables.field(md, "Output variable").orElse(null);
      if (decisionId == null || output == null) {
        problems.add(at + ": needs **Decision id:** and **Output variable:**");
        continue;
      }
      Path dmn = dmnFile(engine, service, decisionId);
      if (dmn == null) {
        problems.add(at + ": no DMN in processes/" + service + " defines " + decisionId);
        continue;
      }
      SpecTables.Table examples = SpecTables.under(md, "Examples").orElse(null);
      if (examples == null || examples.rows().isEmpty()) {
        problems.add(at + ": has no ## Examples table");
        continue;
      }
      boolean literal = "literal".equals(SpecTables.field(md, "Kind").orElse("table"));
      DmnDecision decision = parse(dmn, decisionId, null);
      if (literal != !decision.isDecisionTable()) {
        problems.add(
            at
                + ": the spec says Kind "
                + (literal ? "literal" : "table")
                + ", the DMN is "
                + (!decision.isDecisionTable() ? "a literal expression" : "a table"));
        continue;
      }
      if (literal) {
        String expected = SpecTables.codeBlock(md, "Expression").orElse("").strip();
        String actual = literalText(dmn, decisionId).strip();
        if (!expected.equals(actual)) {
          problems.add(
              at + ": the ## Expression block's expression differs from the DMN: " + actual);
          continue;
        }
      }
      checked += run(at, decision, output, examples, problems);
      for (String heading : SpecTables.headingsStartingWith(md, WITHOUT)) {
        String rule = SpecTables.unquote(heading.substring(WITHOUT.length()));
        SpecTables.Table table = SpecTables.under(md, heading).orElseThrow();
        checked +=
            run(at + " (" + heading + ")", parse(dmn, decisionId, rule), output, table, problems);
      }
    }
    return checked;
  }

  /** The FEEL text of a literal decision, as the DMN holds it. */
  private static String literalText(Path dmn, String decisionId) throws IOException {
    try (InputStream in = Files.newInputStream(dmn)) {
      DmnModelInstance model = Dmn.readModelFromStream(in);
      ModelElementInstance decision = model.getModelElementById(decisionId);
      for (LiteralExpression literal : decision.getChildElementsByType(LiteralExpression.class)) {
        return literal.getText().getTextContent();
      }
      return "";
    }
  }

  private static int run(
      String at,
      DmnDecision decision,
      String output,
      SpecTables.Table table,
      List<String> problems) {
    if (!table.header().contains(output)) {
      problems.add(at + ": the examples have no '" + output + "' column");
      return 0;
    }
    int row = 0;
    for (Map<String, String> example : table.rows()) {
      row++;
      VariableMap variables = Variables.createVariables();
      try {
        for (String column : table.header()) {
          if (!column.equals(output)) {
            variables.putValue(column, value(example.get(column)));
          }
        }
        Object expected = value(example.get(output));
        DmnDecisionResult result = DMN.evaluateDecision(decision, variables);
        if (result.size() != 1) {
          problems.add(at + " row " + row + ": " + result.size() + " rules matched, expected 1");
          continue;
        }
        Object actual = result.getSingleEntry();
        if (!String.valueOf(expected).equals(String.valueOf(actual))) {
          problems.add(
              at + " row " + row + " " + variables + ": " + actual + ", expected " + expected);
        }
      } catch (IOException e) {
        problems.add(at + " row " + row + ": a value is no JSON literal (" + e.getMessage() + ")");
      }
    }
    return row;
  }

  /**
   * A cell as a JSON literal: numbers keep integer or double, strings and null as they are, a list
   * or an object becomes a Spin JSON value (as the engine stores a form's Json variable).
   */
  private static Object value(String cell) throws IOException {
    JsonNode node = JSON.readTree(SpecTables.unquote(cell));
    if (node == null || node.isNull()) {
      return null;
    }
    if (node.isIntegralNumber()) {
      return node.canConvertToInt() ? node.intValue() : node.longValue();
    }
    if (node.isNumber()) {
      return node.doubleValue();
    }
    if (node.isBoolean()) {
      return node.booleanValue();
    }
    if (node.isTextual()) {
      return node.textValue();
    }
    if (node.isContainerNode()) {
      return Spin.JSON(node.toString());
    }
    throw new IOException(cell);
  }

  private static DmnDecision parse(Path dmn, String decisionId, String withoutRule)
      throws IOException {
    try (InputStream in = Files.newInputStream(dmn)) {
      DmnModelInstance model = Dmn.readModelFromStream(in);
      if (withoutRule != null) {
        ModelElementInstance rule = model.getModelElementById(withoutRule);
        if (rule == null) {
          throw new IllegalStateException(dmn.getFileName() + " has no rule " + withoutRule);
        }
        rule.getParentElement().removeChildElement(rule);
      }
      return DMN.parseDecision(decisionId, model);
    }
  }

  private static Path dmnFile(Path engine, String service, String decisionId) throws IOException {
    Path dir = engine.resolve("processes").resolve(service);
    if (!Files.isDirectory(dir)) {
      return null;
    }
    try (Stream<Path> files = Files.list(dir)) {
      for (Path f : files.filter(p -> p.toString().endsWith(".dmn")).toList()) {
        if (Files.readString(f).contains("id=\"" + decisionId + "\"")) {
          return f;
        }
      }
    }
    return null;
  }

  private static List<Path> decisionSpecs(Path specs) throws IOException {
    if (!Files.isDirectory(specs)) {
      return List.of();
    }
    try (Stream<Path> walk = Files.walk(specs)) {
      return walk.filter(
              p ->
                  p.getParent() != null
                      && p.getParent().getFileName().toString().equals("decisions")
                      && p.toString().endsWith(".md"))
          .sorted()
          .toList();
    }
  }
}
