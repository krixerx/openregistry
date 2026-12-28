package com.openregistry.engine.pack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the tables and code blocks of a service spec, in the shape of the service-builder template.
 */
final class SpecTables {

  private SpecTables() {}

  /** Cells keep their backticks. */
  record Table(List<String> header, List<Map<String, String>> rows) {}

  static Optional<Table> under(String markdown, String heading) {
    String[] lines = markdown.replace("\r\n", "\n").split("\n");
    for (int i = 0; i < lines.length; i++) {
      if (isHeading(lines[i]) && headingText(lines[i]).equals(heading)) {
        return firstTable(lines, i + 1);
      }
    }
    return Optional.empty();
  }

  static Optional<String> codeBlock(String markdown, String heading) {
    String[] lines = markdown.replace("\r\n", "\n").split("\n");
    for (int i = 0; i < lines.length; i++) {
      if (isHeading(lines[i]) && headingText(lines[i]).equals(heading)) {
        for (int j = i + 1; j < lines.length && !isHeading(lines[j]); j++) {
          if (lines[j].strip().startsWith("```")) {
            StringBuilder block = new StringBuilder();
            for (int k = j + 1; k < lines.length && !lines[k].strip().startsWith("```"); k++) {
              block.append(lines[k]).append('\n');
            }
            return Optional.of(block.toString());
          }
        }
        return Optional.empty();
      }
    }
    return Optional.empty();
  }

  static List<String> headingsStartingWith(String markdown, String prefix) {
    List<String> out = new ArrayList<>();
    for (String line : markdown.replace("\r\n", "\n").split("\n")) {
      if (isHeading(line) && headingText(line).startsWith(prefix)) {
        out.add(headingText(line));
      }
    }
    return out;
  }

  /** The value of a {@code **Label:** `value`} line. */
  static Optional<String> field(String markdown, String label) {
    Matcher m =
        Pattern.compile("\\*\\*" + Pattern.quote(label) + ":\\*\\*\\s*`([^`]+)`").matcher(markdown);
    return m.find() ? Optional.of(m.group(1)) : Optional.empty();
  }

  static String unquote(String cell) {
    String s = cell.strip();
    return s.length() >= 2 && s.startsWith("`") && s.endsWith("`")
        ? s.substring(1, s.length() - 1)
        : s;
  }

  private static boolean isHeading(String line) {
    return line.startsWith("## ") || line.startsWith("### ");
  }

  private static String headingText(String line) {
    return line.replaceFirst("^#+\\s+", "").strip();
  }

  private static Optional<Table> firstTable(String[] lines, int from) {
    int i = from;
    while (i < lines.length && !lines[i].strip().startsWith("|")) {
      if (isHeading(lines[i])) {
        return Optional.empty();
      }
      i++;
    }
    if (i + 1 >= lines.length) {
      return Optional.empty();
    }
    List<String> header = cells(lines[i]);
    List<Map<String, String>> rows = new ArrayList<>();
    for (int r = i + 2; r < lines.length && lines[r].strip().startsWith("|"); r++) {
      List<String> cells = cells(lines[r]);
      Map<String, String> row = new LinkedHashMap<>();
      for (int c = 0; c < header.size(); c++) {
        row.put(header.get(c), c < cells.size() ? cells.get(c) : "");
      }
      rows.add(row);
    }
    return Optional.of(new Table(header, rows));
  }

  /** An escaped pipe stays in its cell. */
  private static List<String> cells(String line) {
    String s = line.strip();
    s = s.substring(1, s.endsWith("|") ? s.length() - 1 : s.length());
    List<String> out = new ArrayList<>();
    StringBuilder cell = new StringBuilder();
    for (int i = 0; i < s.length(); i++) {
      char ch = s.charAt(i);
      if (ch == '\\' && i + 1 < s.length() && s.charAt(i + 1) == '|') {
        cell.append('|');
        i++;
      } else if (ch == '|') {
        out.add(cell.toString().strip());
        cell.setLength(0);
      } else {
        cell.append(ch);
      }
    }
    out.add(cell.toString().strip());
    return out;
  }
}
