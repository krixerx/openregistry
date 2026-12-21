package com.openregistry.backend.services;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;

/** The steps and sequence flows of one BPMN process, in document order. */
public record ServiceModel(String key, String name, List<Step> steps, List<Flow> flows) {

  private static final String BPMN = "http://www.omg.org/spec/BPMN/20100524/MODEL";

  /**
   * A flow node. {@code subProcess} is the enclosing subprocess, {@code defaultTarget} the target
   * of its {@code default=} flow.
   */
  public record Step(
      String id, String name, String type, String subProcess, String defaultTarget) {}

  public record Flow(String source, String target) {}

  static ServiceModel parse(String key, String xml) {
    Document doc = read(xml);
    Element process = null;
    for (Node n = doc.getDocumentElement().getFirstChild(); n != null; n = n.getNextSibling()) {
      if (n instanceof Element e && BPMN.equals(e.getNamespaceURI())) {
        if ("process".equals(e.getLocalName())) {
          process = e;
          break;
        }
      }
    }
    if (process == null) {
      return new ServiceModel(key, null, List.of(), List.of());
    }
    List<Element> stepElements = new ArrayList<>();
    List<Flow> flows = new ArrayList<>();
    Map<String, String> flowTarget = new HashMap<>();
    collect(process, stepElements, flows, flowTarget);
    List<Step> steps = new ArrayList<>();
    for (Element e : stepElements) {
      String defaultFlow = attribute(e, "default");
      steps.add(
          new Step(
              e.getAttribute("id"),
              attribute(e, "name"),
              e.getLocalName(),
              enclosingSubProcess(e, process),
              defaultFlow == null ? null : flowTarget.get(defaultFlow)));
    }
    String name = attribute(process, "name");
    return new ServiceModel(key, name == null ? attribute(process, "id") : name, steps, flows);
  }

  private static void collect(
      Element parent, List<Element> steps, List<Flow> flows, Map<String, String> flowTarget) {
    for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
      if (!(n instanceof Element e) || !BPMN.equals(e.getNamespaceURI())) {
        continue;
      }
      String id = attribute(e, "id");
      if ("sequenceFlow".equals(e.getLocalName())) {
        String source = attribute(e, "sourceRef");
        String target = attribute(e, "targetRef");
        if (id != null && source != null && target != null) {
          flows.add(new Flow(source, target));
          flowTarget.put(id, target);
        }
        continue;
      }
      if (id != null && isFlowNode(e)) {
        steps.add(e);
      }
      if ("subProcess".equals(e.getLocalName())) {
        collect(e, steps, flows, flowTarget);
      }
    }
  }

  private static boolean isFlowNode(Element e) {
    String type = e.getLocalName();
    return type.endsWith("Task")
        || type.endsWith("Event")
        || type.endsWith("Gateway")
        || type.equals("task")
        || type.equals("subProcess")
        || type.equals("callActivity");
  }

  private static String enclosingSubProcess(Element e, Element process) {
    for (Node p = e.getParentNode(); p != null && p != process; p = p.getParentNode()) {
      if (p instanceof Element pe && "subProcess".equals(pe.getLocalName())) {
        return pe.getAttribute("id");
      }
    }
    return null;
  }

  private static String attribute(Element e, String name) {
    String value = e.getAttribute(name);
    return value.isEmpty() ? null : value;
  }

  private static Document read(String xml) {
    try {
      DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
      factory.setNamespaceAware(true);
      factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
      factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
      factory.setXIncludeAware(false);
      factory.setExpandEntityReferences(false);
      return factory.newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
    } catch (Exception e) {
      throw new IllegalStateException("The engine returned BPMN that does not parse", e);
    }
  }
}
