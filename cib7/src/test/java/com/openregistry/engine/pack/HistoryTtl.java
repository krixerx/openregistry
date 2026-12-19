package com.openregistry.engine.pack;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * The engine keeps an ended case's history one day: every BPMN process and DMN decision of a
 * service declares {@code historyTimeToLive="P1D"}. The case history lives in the backend.
 */
final class HistoryTtl {

  static final String TTL = "P1D";

  private HistoryTtl() {}

  /**
   * Every process or decision in {@code xml} without a one-day TTL, each prefixed with {@code
   * name}.
   */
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
      if (!"process".equals(element.getLocalName()) && !"decision".equals(element.getLocalName())) {
        continue;
      }
      String ttl = "";
      for (String ns :
          List.of("http://camunda.org/schema/1.0/bpmn", "http://camunda.org/schema/1.0/dmn")) {
        if (element.hasAttributeNS(ns, "historyTimeToLive")) {
          ttl = element.getAttributeNS(ns, "historyTimeToLive");
        }
      }
      if (!TTL.equals(ttl.strip())) {
        problems.add(
            name
                + " <"
                + element.getLocalName()
                + " id="
                + element.getAttribute("id")
                + ">: historyTimeToLive is '"
                + ttl
                + "', not "
                + TTL);
      }
    }
    return problems;
  }
}
