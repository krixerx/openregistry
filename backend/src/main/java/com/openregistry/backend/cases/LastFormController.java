package com.openregistry.backend.cases;

import com.openregistry.backend.engine.EngineClient;
import com.openregistry.backend.engine.EngineClient.CompletedTask;
import com.openregistry.backend.security.CaseAccessService;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * The Camunda form of a case's last completed user task, from the case's own process version, for
 * the read-only case view. Callers who may not see the case and unknown ids get the same 404.
 */
@RestController
@RequestMapping("/api/cases")
public class LastFormController {

  private static final Logger log = LoggerFactory.getLogger(LastFormController.class);

  private static final String BPMN = "http://www.omg.org/spec/BPMN/20100524/MODEL";
  private static final String CAMUNDA = "http://camunda.org/schema/1.0/bpmn";
  private static final Pattern FORM_ID = Pattern.compile("^[a-z][a-z0-9-]{0,62}$");

  private final CaseAccessService caseAccess;
  private final EngineClient engine;

  public LastFormController(CaseAccessService caseAccess, EngineClient engine) {
    this.caseAccess = caseAccess;
    this.engine = engine;
  }

  @GetMapping("/{processInstanceId}/last-form")
  public ResponseEntity<?> lastForm(@PathVariable String processInstanceId) {
    if (!caseAccess.canAccessCase(processInstanceId)) {
      log.warn(
          "Refused the last form of case {} to {}: no access or no such case",
          processInstanceId,
          caseAccess.callerUsername());
      return notFound();
    }
    CompletedTask task = engine.lastCompletedTask(processInstanceId);
    if (task == null) {
      return notFound();
    }
    String xml = engine.processDefinitionXml(task.processDefinitionId());
    String formId = xml == null ? null : formRef(xml, task.taskDefinitionKey());
    String deploymentId = formId == null ? null : engine.deploymentIdOf(task.processDefinitionId());
    byte[] form =
        deploymentId == null ? null : engine.deploymentResource(deploymentId, formId + ".form");
    if (form == null) {
      log.warn(
          "Case {}: no form for task {} of definition {}",
          processInstanceId,
          task.taskDefinitionKey(),
          task.processDefinitionId());
      return notFound();
    }
    return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(form);
  }

  /** The form ref of one user task in a BPMN document, or {@code null} without a valid one. */
  static String formRef(String bpmnXml, String taskDefinitionKey) {
    try {
      DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
      factory.setNamespaceAware(true);
      factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
      factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
      factory.setXIncludeAware(false);
      factory.setExpandEntityReferences(false);
      NodeList tasks =
          factory
              .newDocumentBuilder()
              .parse(new ByteArrayInputStream(bpmnXml.getBytes(StandardCharsets.UTF_8)))
              .getElementsByTagNameNS(BPMN, "userTask");
      for (int i = 0; i < tasks.getLength(); i++) {
        Element task = (Element) tasks.item(i);
        if (taskDefinitionKey.equals(task.getAttribute("id"))) {
          String ref = task.getAttributeNS(CAMUNDA, "formRef");
          return FORM_ID.matcher(ref).matches() ? ref : null;
        }
      }
      return null;
    } catch (Exception e) {
      log.warn("Unreadable BPMN for task {}: {}", taskDefinitionKey, e.toString());
      return null;
    }
  }

  private static ResponseEntity<ErrorResponse> notFound() {
    return ResponseEntity.status(HttpStatus.NOT_FOUND)
        .body(new ErrorResponse("not_found", "No such case."));
  }

  public record ErrorResponse(String code, String message) {}
}
