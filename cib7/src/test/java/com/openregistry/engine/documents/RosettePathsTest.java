package com.openregistry.engine.documents;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** The engine's rosette against the points the portal's own geometry gave for the same seeds. */
class RosettePathsTest {

  private static final Path VECTORS = Path.of("../frontend/src/components/rosette-vectors.json");
  private static final Pattern POINT = Pattern.compile("([ML])(-?[0-9.]+) (-?[0-9.]+)");

  private record Point(String command, double x, double y) {}

  @Test
  void everyPointIsWithinATenthOfThePortals() throws IOException {
    JsonNode vectors = new ObjectMapper().readTree(Files.readString(VECTORS));
    assertFalse(vectors.isEmpty(), "no test data in " + VECTORS);
    for (JsonNode vector : vectors) {
      String seed = vector.path("seed").asString();
      assertEquals("fine", vector.path("detail").asString(), seed);
      List<String> rings = RosettePaths.of(seed);
      assertEquals(vector.path("rings").size(), rings.size(), seed);
      for (int ring = 0; ring < rings.size(); ring++) {
        String where = seed + " ring " + ring;
        String portal = vector.path("rings").get(ring).asString();
        List<Point> expected = points(portal);
        List<Point> actual = points(rings.get(ring));
        assertFalse(expected.isEmpty(), where);
        assertEquals(expected.size(), actual.size(), where);
        assertEquals(strands(portal), strands(rings.get(ring)), where);
        for (int i = 0; i < expected.size(); i++) {
          assertEquals(expected.get(i).command(), actual.get(i).command(), where + " point " + i);
          assertEquals(expected.get(i).x(), actual.get(i).x(), 0.1001, where + " point " + i);
          assertEquals(expected.get(i).y(), actual.get(i).y(), 0.1001, where + " point " + i);
        }
      }
    }
  }

  private static List<Point> points(String path) {
    List<Point> points = new ArrayList<>();
    Matcher m = POINT.matcher(path);
    while (m.find()) {
      points.add(
          new Point(m.group(1), Double.parseDouble(m.group(2)), Double.parseDouble(m.group(3))));
    }
    return points;
  }

  private static long strands(String path) {
    return path.chars().filter(c -> c == 'Z').count();
  }
}
