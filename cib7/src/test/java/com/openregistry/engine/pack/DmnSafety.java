package com.openregistry.engine.pack;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Attr;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.NodeList;

/**
 * Refuses everything but plain FEEL in a DMN, because other languages can call Java. The word
 * {@code external} is refused even inside a text.
 */
final class DmnSafety {

  /** Without the attribute the engine uses FEEL. */
  static final Set<String> FEEL =
      Set.of(
          "feel",
          "FEEL",
          "https://www.omg.org/spec/DMN/20191111/FEEL/",
          "http://www.omg.org/spec/FEEL/20140401");

  private static final Pattern FORBIDDEN =
      Pattern.compile(
          "\\bexternal\\b|\\bjava\\s*:|\\bclass\\s*:|getClass|forName|Runtime|ProcessBuilder"
              + "|\\bSystem\\s*\\.|\\$\\{|#\\{",
          Pattern.CASE_INSENSITIVE);

  private DmnSafety() {}

  static List<String> problems(String name, String xml) {
    List<String> problems = new ArrayList<>();
    NodeList all;
    try {
      DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
      factory.setNamespaceAware(true);
      factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
      all =
          factory
              .newDocumentBuilder()
              .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)))
              .getElementsByTagNameNS("*", "*");
    } catch (Exception e) {
      return List.of(name + ": not readable XML (" + e.getMessage() + ")");
    }
    for (int i = 0; i < all.getLength(); i++) {
      Element element = (Element) all.item(i);
      String where =
          name + " <" + element.getLocalName() + " id=" + element.getAttribute("id") + ">";
      NamedNodeMap attributes = element.getAttributes();
      for (int a = 0; a < attributes.getLength(); a++) {
        Attr attribute = (Attr) attributes.item(a);
        String local =
            attribute.getLocalName() == null ? attribute.getName() : attribute.getLocalName();
        if (local.equals("expressionLanguage") && !FEEL.contains(attribute.getValue().strip())) {
          problems.add(
              where + ": expressionLanguage " + attribute.getValue() + "; a pack's DMN is FEEL");
        }
      }
      if ("text".equals(element.getLocalName())
          && FORBIDDEN.matcher(element.getTextContent()).find()) {
        problems.add(
            where
                + ": '"
                + element.getTextContent().strip()
                + "' names an external function, Java or an expression placeholder");
      }
    }
    return problems;
  }
}
