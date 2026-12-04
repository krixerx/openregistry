package com.openregistry.engine.policy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.networknt.schema.Schema;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The shared date and time rules of {@code schemas/core-v1.json} (platform API 3.2), as the engine
 * checks a completion with them: strict ISO dates and 24-hour times, the {@code OrEmpty} variants
 * also {@code ""}. The values go into documents and FEEL date arithmetic, so a value outside the
 * pattern must never reach a case.
 */
class CoreDefinitionsTest {

  private static final ObjectMapper JSON = new ObjectMapper();

  private final Schema schema =
      FormSchemaRegistry.load("classpath*:core-defs/*.json").values().iterator().next();

  CoreDefinitionsTest() throws Exception {}

  @Test
  void isoDateAcceptsOnlyRealCalendarDates() {
    for (String ok : List.of("2026-12-07", "2024-02-29", "1999-01-31", "2026-04-30")) {
      assertEquals(List.of(), violations("date", ok), ok);
      assertEquals(List.of(), violations("dateOrEmpty", ok), ok);
    }
    for (String bad :
        List.of(
            "",
            " 2026-12-07",
            "2026-12-07 ",
            "2026-12-7",
            "07/12/2026",
            "2026-13-01",
            "2026-00-10",
            "2026-02-30",
            "2026-04-31",
            "2026-12-00",
            "2026-12-07T08:30",
            "2026-12-07\n",
            "20261207",
            "+2026-12-07")) {
      assertTrue(!violations("date", bad).isEmpty(), "date accepted '" + bad + "'");
    }
    assertEquals(List.of(), violations("dateOrEmpty", ""));
    assertTrue(!violations("dateOrEmpty", "2026-02-30").isEmpty());
    assertTrue(!violations("date", 20261207).isEmpty(), "a number is no date");
  }

  @Test
  void time24AcceptsOnlyHoursAndMinutes() {
    for (String ok : List.of("00:00", "08:30", "23:59", "12:05")) {
      assertEquals(List.of(), violations("time", ok), ok);
      assertEquals(List.of(), violations("timeOrEmpty", ok), ok);
    }
    for (String bad :
        List.of("", "24:00", "8:30", "08:60", "08:30:00", "08.30", "0830", " 08:30", "08:30\n")) {
      assertTrue(!violations("time", bad).isEmpty(), "time accepted '" + bad + "'");
    }
    assertEquals(List.of(), violations("timeOrEmpty", ""));
    assertTrue(!violations("timeOrEmpty", "25:00").isEmpty());
  }

  private List<String> violations(String field, Object value) {
    ObjectNode values = JSON.createObjectNode();
    values.set(field, JSON.valueToTree(value));
    return FormSchemaRegistry.violations(schema, values);
  }
}
