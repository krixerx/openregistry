package com.openregistry.backend.statistics;

import com.openregistry.backend.casehistory.CaseHistory;
import com.openregistry.backend.casehistory.CaseHistoryRepository;
import com.openregistry.backend.casehistory.CaseHistoryStep;
import com.openregistry.backend.casehistory.CaseHistoryStepRepository;
import com.openregistry.backend.engine.EngineClient;
import com.openregistry.backend.statistics.StatisticsAggregator.CaseRow;
import com.openregistry.backend.statistics.StatisticsAggregator.StepRow;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import tools.jackson.databind.JsonNode;

/**
 * Reads the case history records of the period and the engine's open incidents, and hands them to
 * {@link StatisticsAggregator}.
 *
 * <p>Engine calls go through {@link EngineClient}, i.e. as the {@code openregistry-business}
 * service account, not with the caller's token. Access to statistics is decided by the {@code
 * statistics-viewer} realm role alone (see {@code SecurityConfig}). The endpoint returns aggregates
 * plus the open-failure list, never case data.
 *
 * <p>The row caps keep one request bounded; a deployment with real volume should aggregate in SQL
 * (docs/statistics.md).
 */
@Service
@Transactional(readOnly = true)
public class StatisticsService {

  private static final Logger log = LoggerFactory.getLogger(StatisticsService.class);

  static final int MAX_INSTANCES = 10_000;
  static final int MAX_STEPS = 100_000;
  static final int MAX_INCIDENTS = 10_000;
  private static final int MAX_NAMED_DEFINITIONS = 20;

  private final EngineClient engine;
  private final CaseHistoryRepository cases;
  private final CaseHistoryStepRepository steps;

  public StatisticsService(
      EngineClient engine, CaseHistoryRepository cases, CaseHistoryStepRepository steps) {
    this.engine = engine;
    this.cases = cases;
    this.steps = steps;
  }

  public StatisticsReport report(StatisticsQuery query) {
    Instant start = query.from().atStartOfDay(query.zone()).toInstant();
    Instant end = query.to().plusDays(1).atStartOfDay(query.zone()).toInstant();
    boolean filtered = !query.services().isEmpty();

    List<CaseHistory> records =
        filtered
            ? cases.startedBetween(
                start, end, query.services(), PageRequest.of(0, MAX_INSTANCES + 1))
            : cases.startedBetween(start, end, PageRequest.of(0, MAX_INSTANCES + 1));
    boolean truncated = records.size() > MAX_INSTANCES;
    if (truncated) {
      records = records.subList(0, MAX_INSTANCES);
    }
    List<CaseHistoryStep> stepRecords =
        records.isEmpty()
            ? List.of()
            : filtered
                ? steps.ofCasesStartedBetween(
                    start, end, query.services(), PageRequest.of(0, MAX_STEPS + 1))
                : steps.ofCasesStartedBetween(start, end, PageRequest.of(0, MAX_STEPS + 1));
    if (stepRecords.size() > MAX_STEPS) {
      truncated = true;
      stepRecords = stepRecords.subList(0, MAX_STEPS);
    }
    boolean anyRunning = records.stream().anyMatch(c -> CaseHistory.RUNNING.equals(c.getStatus()));
    List<JsonNode> incidents = anyRunning ? engine.openIncidents(MAX_INCIDENTS) : List.of();

    List<CaseRow> caseRows =
        records.stream()
            .map(
                c ->
                    new CaseRow(
                        c.getProcessInstanceId(),
                        c.getServiceKey(),
                        c.getCaseNumber(),
                        c.getStartedBy(),
                        c.getStatus(),
                        c.getOutcome(),
                        c.getStartedAt(),
                        c.getEndedAt()))
            .toList();
    List<StepRow> stepRows =
        stepRecords.stream()
            .map(
                s ->
                    new StepRow(
                        s.getProcessInstanceId(),
                        s.getTaskKey(),
                        s.getName(),
                        "user".equals(s.getKind()),
                        s.getStatus(),
                        s.getAssignee(),
                        s.getCreatedAt(),
                        s.getEndedAt()))
            .toList();

    return StatisticsAggregator.aggregate(
        query,
        engine.latestProcessDefinitions(),
        caseRows,
        stepRows,
        incidents,
        activityNames(incidents),
        truncated);
  }

  /**
   * Activity names by {@code <processDefinitionId>:<activityId>} for the incidents' definitions.
   */
  private Map<String, String> activityNames(List<JsonNode> incidents) {
    Set<String> definitionIds = new LinkedHashSet<>();
    for (JsonNode incident : incidents) {
      JsonNode id = incident.path("processDefinitionId");
      if (id.isString() && definitionIds.size() < MAX_NAMED_DEFINITIONS) {
        definitionIds.add(id.asString());
      }
    }
    Map<String, String> names = new HashMap<>();
    for (String definitionId : definitionIds) {
      String xml = engine.processDefinitionXml(definitionId);
      if (xml != null) {
        names.putAll(namesIn(definitionId, xml));
      }
    }
    return names;
  }

  /** The {@code name} of every BPMN element that has one, keyed by definition and element id. */
  static Map<String, String> namesIn(String definitionId, String bpmnXml) {
    Map<String, String> names = new HashMap<>();
    try {
      DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
      factory.setNamespaceAware(true);
      factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
      factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
      factory.setXIncludeAware(false);
      factory.setExpandEntityReferences(false);
      NodeList elements =
          factory
              .newDocumentBuilder()
              .parse(new ByteArrayInputStream(bpmnXml.getBytes(StandardCharsets.UTF_8)))
              .getElementsByTagNameNS("*", "*");
      for (int i = 0; i < elements.getLength(); i++) {
        Element element = (Element) elements.item(i);
        String id = element.getAttribute("id");
        String name = element.getAttribute("name");
        if (!id.isEmpty() && !name.isBlank()) {
          names.put(definitionId + ":" + id, name);
        }
      }
    } catch (Exception e) {
      log.warn("Unreadable BPMN of definition {}: {}", definitionId, e.toString());
    }
    return names;
  }
}
