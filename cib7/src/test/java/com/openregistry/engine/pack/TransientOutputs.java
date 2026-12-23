package com.openregistry.engine.pack;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * The transient-output rule: a value mapped through {@code pdf.transientBytes} or {@code
 * pdf.transientName} lives only until the transaction commits, so every task that reads it must be
 * reached from its producer with no async boundary and no wait state in between.
 */
final class TransientOutputs {

  private static final Pattern TRANSIENT = Pattern.compile("pdf\\.transient(Bytes|Name)\\(");

  private static final Pattern DOCUMENT = Pattern.compile("documents\\.html\\(\"([a-z0-9-]+)\"");

  private static final String TOKEN = "certificateToken";
  private static final String ISSUE = "/rpc/issue_certificate";
  private static final Pattern STORED_ANSWER =
      Pattern.compile("\\$\\{S\\(response\\)\\.prop\\('(number|issuedOn)'\\)\\.stringValue\\(\\)}");
  private static final String TOKEN_ANSWER =
      "${pdf.transientName(S(response).prop('token').stringValue())}";

  private static final Set<String> FLOW_NODES =
      Set.of(
          "task",
          "serviceTask",
          "sendTask",
          "scriptTask",
          "businessRuleTask",
          "userTask",
          "manualTask",
          "receiveTask",
          "callActivity",
          "subProcess",
          "startEvent",
          "endEvent",
          "intermediateCatchEvent",
          "intermediateThrowEvent",
          "exclusiveGateway",
          "parallelGateway",
          "inclusiveGateway",
          "eventBasedGateway");

  private static final Set<String> WAIT_STATES =
      Set.of(
          "userTask",
          "receiveTask",
          "manualTask",
          "intermediateCatchEvent",
          "eventBasedGateway",
          "callActivity",
          "subProcess");

  private TransientOutputs() {}

  /**
   * Every mapping that could store a certificate's token: an output that is named or reads {@code
   * certificateToken}, or one of the issuing connector other than its number and date, whose value
   * is not exactly {@link #TOKEN_ANSWER}; and a task's own input that reads it, which becomes a
   * stored local variable. The token opens the certificate's public page and must reach neither the
   * engine's tables nor its history.
   */
  static List<String> tokenProblems(String name, String xml) {
    List<String> problems = new ArrayList<>();
    for (Element output : all(root(xml))) {
      if ("inputParameter".equals(output.getLocalName())
          && !"connector".equals(output.getParentNode().getParentNode().getLocalName())
          && output.getTextContent().contains(TOKEN)) {
        problems.add(
            name
                + ": task input "
                + output.getAttribute("name")
                + " stores the certificate's token");
      }
      if (!"outputParameter".equals(output.getLocalName())) {
        continue;
      }
      String value = output.getTextContent().strip();
      boolean token = TOKEN.equals(output.getAttribute("name")) || value.contains(TOKEN);
      boolean issued = output.getParentNode().getTextContent().contains(ISSUE);
      if ((token || issued && !STORED_ANSWER.matcher(value).matches())
          && !TOKEN_ANSWER.equals(value)) {
        problems.add(
            name
                + ": output "
                + output.getAttribute("name")
                + " may store the certificate's token; map it as certificateToken through"
                + " "
                + TOKEN_ANSWER);
      }
    }
    return problems;
  }

  private static Element root(String xml) {
    try {
      DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
      factory.setNamespaceAware(true);
      factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
      return factory
          .newDocumentBuilder()
          .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)))
          .getDocumentElement();
    } catch (Exception e) {
      throw new IllegalArgumentException("not readable XML (" + e.getMessage() + ")", e);
    }
  }

  /**
   * Every reader of a transient output in {@code xml} that its producer does not reach in the same
   * transaction, prefixed with {@code name}. {@code resources} resolves a task's {@code
   * camunda:script resource}, whose template counts as part of the task.
   */
  static List<String> problems(String name, String xml, Path resources) {
    Element root;
    try {
      root = root(xml);
    } catch (IllegalArgumentException e) {
      return List.of(name + ": " + e.getMessage());
    }
    Map<String, Element> nodes = new HashMap<>();
    Map<String, List<String>> next = new HashMap<>();
    Map<String, Integer> incoming = new HashMap<>();
    for (Element e : all(root)) {
      if (FLOW_NODES.contains(e.getLocalName())) {
        nodes.put(e.getAttribute("id"), e);
      } else if ("sequenceFlow".equals(e.getLocalName())) {
        next.computeIfAbsent(e.getAttribute("sourceRef"), k -> new ArrayList<>())
            .add(e.getAttribute("targetRef"));
        incoming.merge(e.getAttribute("targetRef"), 1, Integer::sum);
      }
    }
    List<String> problems = new ArrayList<>();
    for (Element output : all(root)) {
      if (!"outputParameter".equals(output.getLocalName())
          || !TRANSIENT.matcher(output.getTextContent()).find()) {
        continue;
      }
      Element producer = owner(output, nodes);
      if (producer == null) {
        problems.add(name + ": transient output " + output.getAttribute("name") + " has no task");
        continue;
      }
      String variable = output.getAttribute("name");
      Pattern read = Pattern.compile("\\b" + Pattern.quote(variable) + "\\b");
      Set<String> reached = reached(producer, nodes, next, incoming);
      for (Element node : nodes.values()) {
        if (node == producer || !read.matcher(text(node, resources)).find()) {
          continue;
        }
        if (!reached.contains(node.getAttribute("id"))) {
          problems.add(
              name
                  + " <"
                  + node.getLocalName()
                  + " id="
                  + node.getAttribute("id")
                  + ">: reads transient "
                  + variable
                  + " of "
                  + producer.getAttribute("id")
                  + " across an async boundary or a wait state, where it no longer exists");
        }
      }
    }
    return problems;
  }

  private static Set<String> reached(
      Element producer,
      Map<String, Element> nodes,
      Map<String, List<String>> next,
      Map<String, Integer> incoming) {
    Set<String> reached = new HashSet<>();
    if (isTrue(producer, "asyncAfter")) {
      return reached;
    }
    Deque<String> queue =
        new ArrayDeque<>(next.getOrDefault(producer.getAttribute("id"), List.of()));
    while (!queue.isEmpty()) {
      String id = queue.poll();
      Element node = nodes.get(id);
      if (node == null || reached.contains(id) || isTrue(node, "asyncBefore")) {
        continue;
      }
      reached.add(id);
      boolean join =
          node.getLocalName().endsWith("Gateway")
              && !"exclusiveGateway".equals(node.getLocalName())
              && incoming.getOrDefault(id, 0) > 1;
      if (WAIT_STATES.contains(node.getLocalName()) || join || isTrue(node, "asyncAfter")) {
        continue;
      }
      queue.addAll(next.getOrDefault(id, List.of()));
    }
    return reached;
  }

  private static boolean isTrue(Element node, String attribute) {
    return "true".equals(node.getAttributeNS("http://camunda.org/schema/1.0/bpmn", attribute));
  }

  private static Element owner(Element e, Map<String, Element> nodes) {
    for (Node n = e.getParentNode(); n instanceof Element p; n = p.getParentNode()) {
      if (nodes.containsKey(p.getAttribute("id")) && nodes.get(p.getAttribute("id")) == p) {
        return p;
      }
    }
    return null;
  }

  /**
   * A node's own text without its documentation, plus the templates it names and the documents
   * those render.
   */
  private static String text(Element node, Path resources) {
    StringBuilder out = new StringBuilder();
    collect(node, resources, out);
    return out.toString();
  }

  private static void collect(Element e, Path resources, StringBuilder out) {
    if ("documentation".equals(e.getLocalName())) {
      return;
    }
    String resource = e.getAttribute("resource");
    if (!resource.isEmpty() && resources != null) {
      Path file = resources.resolve(resource);
      try {
        if (Files.isRegularFile(file)) {
          String template = Files.readString(file);
          out.append(template).append('\n');
          Matcher document = DOCUMENT.matcher(template);
          while (document.find()) {
            appendDocument(resources, document.group(1), out);
          }
        }
      } catch (IOException ex) {
        out.append(resource).append('\n');
      }
    }
    NodeList children = e.getChildNodes();
    for (int i = 0; i < children.getLength(); i++) {
      Node c = children.item(i);
      if (c instanceof Element child) {
        collect(child, resources, out);
      } else if (c.getNodeType() == Node.TEXT_NODE || c.getNodeType() == Node.CDATA_SECTION_NODE) {
        out.append(c.getNodeValue());
      }
    }
  }

  /** A PDF document in every language it has. */
  private static void appendDocument(Path resources, String name, StringBuilder out)
      throws IOException {
    Path folder = resources.resolve("documents/pdf");
    if (!Files.isDirectory(folder)) {
      return;
    }
    try (Stream<Path> files = Files.list(folder)) {
      for (Path file :
          files
              .filter(f -> f.getFileName().toString().matches(name + "(_[a-z]{2})?\\.ftlh"))
              .toList()) {
        out.append(Files.readString(file)).append('\n');
      }
    }
  }

  private static List<Element> all(Element root) {
    List<Element> out = new ArrayList<>();
    NodeList list = root.getElementsByTagNameNS("*", "*");
    for (int i = 0; i < list.getLength(); i++) {
      out.add((Element) list.item(i));
    }
    return out;
  }
}
