package com.openregistry.engine.pack;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * The multi-instance rule of the service-builder's flow patterns (SKILL.md § 5, platform API 3.2):
 * a loop over a list is a multi-instance <em>subprocess</em>, never a multi-instance service, send
 * or business rule task, and every connector output inside the subprocess is a local variable of
 * each instance (a {@code camunda:inputParameter} of the subprocess), so one item's bytes or ids
 * cannot overwrite another's at process scope.
 */
final class BpmnPatterns {

  private static final String CAMUNDA = "http://camunda.org/schema/1.0/bpmn";

  private static final Set<String> NO_LOOP = Set.of("serviceTask", "sendTask", "businessRuleTask");

  private BpmnPatterns() {}

  /** Every rule {@code xml} breaks, each prefixed with {@code name}; empty when it conforms. */
  static List<String> problems(String name, String xml) {
    List<String> problems = new ArrayList<>();
    NodeList loops;
    try {
      DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
      factory.setNamespaceAware(true);
      factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
      loops =
          factory
              .newDocumentBuilder()
              .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)))
              .getElementsByTagNameNS("*", "multiInstanceLoopCharacteristics");
    } catch (Exception e) {
      return List.of(name + ": not readable XML (" + e.getMessage() + ")");
    }
    for (int i = 0; i < loops.getLength(); i++) {
      Element activity = (Element) loops.item(i).getParentNode();
      String where =
          name + " <" + activity.getLocalName() + " id=" + activity.getAttribute("id") + ">";
      if (NO_LOOP.contains(activity.getLocalName())) {
        problems.add(
            where + ": a multi-instance task; loop with a multi-instance subprocess instead");
        continue;
      }
      if (!"subProcess".equals(activity.getLocalName())) {
        continue;
      }
      Set<String> locals = new HashSet<>();
      for (Element input : children(activity, "inputParameter")) {
        if (ownedBy(input, activity)) {
          locals.add(input.getAttribute("name"));
        }
      }
      for (Element output : children(activity, "outputParameter")) {
        String variable = output.getAttribute("name");
        if (!locals.contains(variable)) {
          problems.add(
              where
                  + ": the connector output '"
                  + variable
                  + "' is not a local variable of each instance (camunda:inputParameter of the"
                  + " subprocess)");
        }
      }
    }
    return problems;
  }

  /** Every camunda element of that local name below {@code parent}. */
  private static List<Element> children(Element parent, String localName) {
    NodeList nodes = parent.getElementsByTagNameNS(CAMUNDA, localName);
    List<Element> out = new ArrayList<>();
    for (int i = 0; i < nodes.getLength(); i++) {
      out.add((Element) nodes.item(i));
    }
    return out;
  }

  /** Whether the parameter is the subprocess's own (its extensionElements), not an inner task's. */
  private static boolean ownedBy(Element parameter, Element subProcess) {
    Node inputOutput = parameter.getParentNode();
    Node extensions = inputOutput == null ? null : inputOutput.getParentNode();
    return extensions != null && extensions.getParentNode() == subProcess;
  }
}
