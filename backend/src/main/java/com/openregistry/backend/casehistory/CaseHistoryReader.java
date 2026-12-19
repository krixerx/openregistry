package com.openregistry.backend.casehistory;

import com.openregistry.backend.casehistory.CaseViews.CaseHistoryView;
import com.openregistry.backend.casehistory.CaseViews.CasePage;
import com.openregistry.backend.casehistory.CaseViews.CaseStepView;
import com.openregistry.backend.casehistory.CaseViews.CaseSummary;
import jakarta.persistence.criteria.Predicate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * Reads the case history records and turns them into the read API's views. Callers decide who may
 * see what; every query here leaves tombstones (deleted drafts) out.
 */
@Service
@Transactional(readOnly = true)
public class CaseHistoryReader {

  public static final int MAX_PAGE_SIZE = 200;

  /** The case statuses a reader may filter on; {@code deleted} is never shown. */
  public static final Set<String> STATUSES =
      Set.of(CaseHistory.RUNNING, CaseHistory.COMPLETED, CaseHistory.CANCELLED);

  private static final Sort NEWEST_FIRST =
      Sort.by(Sort.Order.desc("startedAt"), Sort.Order.asc("processInstanceId"));

  private final CaseHistoryRepository cases;
  private final CaseHistoryStepRepository steps;
  private final ObjectMapper json;

  public CaseHistoryReader(
      CaseHistoryRepository cases, CaseHistoryStepRepository steps, ObjectMapper json) {
    this.cases = cases;
    this.steps = steps;
    this.json = json;
  }

  /** The record with this id, tombstones included, so a caller can tell deleted from unknown. */
  public Optional<CaseHistory> find(String processInstanceId) {
    return cases.findById(processInstanceId);
  }

  public CasePage startedBy(String username, int page, int size) {
    Page<CaseHistory> result = cases.startedBy(username, pageRequest(page, size, Sort.unsorted()));
    return toPage(result);
  }

  public long countStartedBy(String username) {
    return cases.countStartedBy(username);
  }

  /** Every case, for reviewers; {@code service} and {@code status} narrow it when given. */
  public CasePage all(String service, String status, int page, int size) {
    Specification<CaseHistory> spec =
        (root, query, cb) -> cb.notEqual(root.get("status"), CaseHistory.DELETED);
    if (service != null) {
      spec = spec.and((root, query, cb) -> cb.equal(root.get("serviceKey"), service));
    }
    if (status != null) {
      spec = spec.and((root, query, cb) -> cb.equal(root.get("status"), status));
    }
    return toPage(cases.findAll(spec, pageRequest(page, size, NEWEST_FIRST)));
  }

  /**
   * Newest cases, at most {@code limit}, that match every given filter and at least one keyword in
   * the case number, service or case data. {@code starter} null means every case (a reviewer); the
   * scope is part of the query. Keywords must be lower-case letters and digits only.
   */
  public List<CaseHistory> search(
      String starter, String service, String status, Set<String> keywords, int limit) {
    Specification<CaseHistory> spec =
        (root, query, cb) -> cb.notEqual(root.get("status"), CaseHistory.DELETED);
    if (starter != null) {
      spec = spec.and((root, query, cb) -> cb.equal(root.get("startedBy"), starter));
    }
    if (service != null) {
      spec = spec.and((root, query, cb) -> cb.equal(root.get("serviceKey"), service));
    }
    if (status != null) {
      spec = spec.and((root, query, cb) -> cb.equal(root.get("status"), status));
    }
    if (!keywords.isEmpty()) {
      spec =
          spec.and(
              (root, query, cb) ->
                  cb.or(
                      keywords.stream()
                          .flatMap(
                              k ->
                                  Stream.of("caseNumber", "serviceKey", "data")
                                      .map(
                                          f ->
                                              cb.like(
                                                  cb.lower(root.<String>get(f)), "%" + k + "%")))
                          .toArray(Predicate[]::new)));
    }
    return cases.findAll(spec, PageRequest.of(0, limit, NEWEST_FIRST)).getContent();
  }

  public Optional<CaseHistoryView> history(String processInstanceId) {
    return cases
        .findById(processInstanceId)
        .filter(c -> !c.isDeleted())
        .map(
            c -> {
              List<CaseStepView> all =
                  steps.findByProcessInstanceIdOrderByPosition(processInstanceId).stream()
                      .map(CaseStepView::of)
                      .toList();
              CaseStepView open =
                  all.stream()
                      .filter(s -> CaseHistoryStep.OPEN.equals(s.status()))
                      .findFirst()
                      .orElse(null);
              ObjectNode data = data(c);
              return new CaseHistoryView(
                  c.getProcessInstanceId(),
                  c.getCaseNumber(),
                  c.getServiceKey(),
                  c.getProcessDefinitionId(),
                  c.getStartedBy(),
                  c.getStatus(),
                  c.getOutcome(),
                  c.getStartedAt(),
                  c.getEndedAt(),
                  open,
                  sendBackReason(c, open, data),
                  applicantName(data),
                  c.getAssistedBy(),
                  ownerContacts(c, data),
                  c.getCaseLanguage(),
                  data,
                  all);
            });
  }

  public List<String> idsStartedBy(String username, int limit) {
    return cases.idsStartedBy(username, PageRequest.of(0, limit));
  }

  public List<String> draftIdsStartedBy(String username) {
    return cases.draftIdsStartedBy(username);
  }

  public Set<String> completedUserStepAssignees(String processInstanceId) {
    return steps.completedUserStepAssignees(processInstanceId);
  }

  public Optional<CaseHistoryStep> lastCompletedUserStep(String processInstanceId) {
    return steps.completedUserStepsLatestFirst(processInstanceId, PageRequest.of(0, 1)).stream()
        .findFirst();
  }

  /** The case data as an object; an empty one when the record holds none. */
  public ObjectNode data(CaseHistory record) {
    if (record.getData() != null && json.readTree(record.getData()) instanceof ObjectNode node) {
      return node;
    }
    return JsonNodeFactory.instance.objectNode();
  }

  private static Pageable pageRequest(int page, int size, Sort sort) {
    return PageRequest.of(Math.max(page, 0), Math.clamp(size, 1, MAX_PAGE_SIZE), sort);
  }

  private CasePage toPage(Page<CaseHistory> result) {
    List<CaseHistory> records = result.getContent();
    Map<String, CaseStepView> openSteps = new LinkedHashMap<>();
    if (!records.isEmpty()) {
      for (CaseHistoryStep step :
          steps.findByProcessInstanceIdInAndStatusOrderByPosition(
              records.stream().map(CaseHistory::getProcessInstanceId).toList(),
              CaseHistoryStep.OPEN)) {
        openSteps.putIfAbsent(step.getProcessInstanceId(), CaseStepView.of(step));
      }
    }
    List<CaseSummary> items = new ArrayList<>(records.size());
    for (CaseHistory c : records) {
      CaseStepView open = openSteps.get(c.getProcessInstanceId());
      ObjectNode data = data(c);
      items.add(
          new CaseSummary(
              c.getProcessInstanceId(),
              c.getCaseNumber(),
              c.getServiceKey(),
              c.getProcessDefinitionId(),
              c.getStartedBy(),
              c.getStatus(),
              c.getOutcome(),
              c.getStartedAt(),
              c.getEndedAt(),
              open,
              sendBackReason(c, open, data),
              applicantName(data),
              c.getAssistedBy(),
              ownerContacts(c, data)));
    }
    return new CasePage(items, result.getTotalElements(), result.getNumber(), result.getSize());
  }

  /**
   * The send-back reason only while the case waits for the applicant's correction: running, with
   * the open user step back with the starter. An older reason stays in the data after resubmission.
   */
  private static String sendBackReason(CaseHistory c, CaseStepView open, ObjectNode data) {
    String reason = text(data.get("sendBackReason"));
    boolean waitingForCorrection =
        CaseHistory.RUNNING.equals(c.getStatus())
            && open != null
            && "user".equals(open.kind())
            && open.assignee() != null
            && open.assignee().equals(c.getStartedBy());
    return waitingForCorrection && reason != null ? reason : null;
  }

  /**
   * The contacts of an assisted case's person as the registry gave them at the start, so the
   * worklist can show whom to call; {@code null} for a self-started case.
   */
  private static JsonNode ownerContacts(CaseHistory c, ObjectNode data) {
    if (c.getAssistedBy() == null) {
      return null;
    }
    JsonNode contacts = data.path("personSnapshot").path("contacts");
    return contacts.isArray() ? contacts : null;
  }

  private static String applicantName(ObjectNode data) {
    String first = text(data.get("firstName"));
    String last = text(data.get("lastName"));
    String name = ((first == null ? "" : first) + " " + (last == null ? "" : last)).trim();
    return name.isEmpty() ? null : name;
  }

  private static String text(JsonNode value) {
    if (value == null || !value.isValueNode() || value.isNull()) {
      return null;
    }
    String text = value.asString().trim();
    return text.isEmpty() ? null : text;
  }
}
