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
 * A loop over a list must be a multi-instance subprocess with local connector outputs, so one item
 * cannot overwrite another's (service-builder skill, § 5).
 */
final class BpmnPatterns {

  private static final String CAMUNDA = "http://camunda.org/schema/1.0/bpmn";

  private static final Set<String> NO_LOOP = Set.of("serviceTask", "sendTask", "businessRuleTask");

  private BpmnPatterns() {}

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

  private static List<Element> children(Element parent, String localName) {
    NodeList nodes = parent.getElementsByTagNameNS(CAMUNDA, localName);
    List<Element> out = new ArrayList<>();
    for (int i = 0; i < nodes.getLength(); i++) {
      out.add((Element) nodes.item(i));
    }
    return out;
  }

  /** False for a parameter of a task inside the subprocess. */
  private static boolean ownedBy(Element parameter, Element subProcess) {
    Node inputOutput = parameter.getParentNode();
    Node extensions = inputOutput == null ? null : inputOutput.getParentNode();
    return extensions != null && extensions.getParentNode() == subProcess;
  }
}
