package com.openregistry.backend.casehistory;

import com.openregistry.backend.casehistory.CaseViews.CaseHistoryView;
import com.openregistry.backend.casehistory.CaseViews.CasePage;
import com.openregistry.backend.casehistory.CaseViews.CaseStepView;
import com.openregistry.backend.casehistory.CaseViews.CaseSummary;
import jakarta.persistence.criteria.Predicate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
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

/** Reads the case history for the API, without deleted drafts. Callers decide who may see what. */
@Service
@Transactional(readOnly = true)
public class CaseHistoryReader {

  public static final int MAX_PAGE_SIZE = 200;

  /** {@code deleted} is never shown. */
  public static final Set<String> STATUSES =
      Set.of(CaseHistory.RUNNING, CaseHistory.COMPLETED, CaseHistory.CANCELLED);

  private static final String SEND_BACK = "sendback";

  private static final Sort NEWEST_FIRST =
      Sort.by(Sort.Order.desc("startedAt"), Sort.Order.asc("processInstanceId"));

  private final CaseHistoryRepository caseHistoryRepository;
  private final CaseHistoryStepRepository caseHistoryStepRepository;
  private final ObjectMapper objectMapper;

  public CaseHistoryReader(
      CaseHistoryRepository caseHistoryRepository,
      CaseHistoryStepRepository caseHistoryStepRepository,
      ObjectMapper objectMapper) {
    this.caseHistoryRepository = caseHistoryRepository;
    this.caseHistoryStepRepository = caseHistoryStepRepository;
    this.objectMapper = objectMapper;
  }

  /** Deleted cases included, so a caller can tell deleted from unknown. */
  public Optional<CaseHistory> find(String processInstanceId) {
    return caseHistoryRepository.findById(processInstanceId);
  }

  public CasePage startedBy(String username, int page, int size) {
    Page<CaseHistory> result =
        caseHistoryRepository.startedBy(username, pageRequest(page, size, Sort.unsorted()));
    return toPage(result);
  }

  public long countStartedBy(String username) {
    return caseHistoryRepository.countStartedBy(username);
  }

  /** {@code service} and {@code status} may be null. */
  public CasePage all(String service, String status, int page, int size) {
    Specification<CaseHistory> spec =
        (root, query, cb) -> cb.notEqual(root.get("status"), CaseHistory.DELETED);
    if (service != null) {
      spec = spec.and((root, query, cb) -> cb.equal(root.get("serviceKey"), service));
    }
    if (status != null) {
      spec = spec.and((root, query, cb) -> cb.equal(root.get("status"), status));
    }
    return toPage(caseHistoryRepository.findAll(spec, pageRequest(page, size, NEWEST_FIRST)));
  }

  /**
   * A null {@code starter} means every case. Keywords must be lower-case letters and digits,
   * because they go into LIKE.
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
                                  Stream.of("caseNumber", "serviceKey", "applicantName", "data")
                                      .map(
                                          f ->
                                              cb.like(
                                                  cb.lower(root.<String>get(f)), "%" + k + "%")))
                          .toArray(Predicate[]::new)));
    }
    return caseHistoryRepository.findAll(spec, PageRequest.of(0, limit, NEWEST_FIRST)).getContent();
  }

  public Optional<CaseHistoryView> history(String processInstanceId) {
    return caseHistoryRepository
        .findById(processInstanceId)
        .filter(c -> !c.isDeleted())
        .map(
            c -> {
              List<CaseHistoryStep> recorded =
                  caseHistoryStepRepository.findByProcessInstanceIdOrderByPosition(
                      processInstanceId);
              List<CaseStepView> all = recorded.stream().map(CaseStepView::of).toList();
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
                  stepsDone(recorded),
                  sendBackReason(c, open, data),
                  c.getApplicantName(),
                  c.getAssistedBy(),
                  ownerContacts(c, data),
                  c.getCaseLanguage(),
                  data,
                  all);
            });
  }

  public List<String> idsStartedBy(String username, int limit) {
    return caseHistoryRepository.idsStartedBy(username, PageRequest.of(0, limit));
  }

  public List<String> draftIdsStartedBy(String username) {
    return caseHistoryRepository.draftIdsStartedBy(username);
  }

  public Optional<CaseHistoryStep> lastCompletedUserStep(String processInstanceId) {
    return caseHistoryStepRepository
        .completedUserStepsLatestFirst(processInstanceId, PageRequest.of(0, 1))
        .stream()
        .findFirst();
  }

  /** Empty when the record holds none. */
  public ObjectNode data(CaseHistory record) {
    if (record.getData() != null
        && objectMapper.readTree(record.getData()) instanceof ObjectNode node) {
      return node;
    }
    return JsonNodeFactory.instance.objectNode();
  }

  private static Pageable pageRequest(int page, int size, Sort sort) {
    return PageRequest.of(Math.max(page, 0), Math.clamp(size, 1, MAX_PAGE_SIZE), sort);
  }

  private CasePage toPage(Page<CaseHistory> result) {
    List<CaseHistory> records = result.getContent();
    Map<String, List<CaseHistoryStep>> stepsByCase =
        records.isEmpty()
            ? Map.of()
            : caseHistoryStepRepository
                .findByProcessInstanceIdInOrderByPosition(
                    records.stream().map(CaseHistory::getProcessInstanceId).toList())
                .stream()
                .collect(Collectors.groupingBy(CaseHistoryStep::getProcessInstanceId));
    List<CaseSummary> items = new ArrayList<>(records.size());
    for (CaseHistory c : records) {
      List<CaseHistoryStep> recorded =
          stepsByCase.getOrDefault(c.getProcessInstanceId(), List.of());
      CaseStepView open =
          recorded.stream()
              .filter(s -> CaseHistoryStep.OPEN.equals(s.getStatus()))
              .findFirst()
              .map(CaseStepView::of)
              .orElse(null);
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
              stepsDone(recorded),
              sendBackReason(c, open, data),
              c.getApplicantName(),
              c.getAssistedBy(),
              ownerContacts(c, data)));
    }
    return new CasePage(items, result.getTotalElements(), result.getNumber(), result.getSize());
  }

  /**
   * A task that first came after the open one does not count: the case went back, so it comes
   * again.
   */
  static int stepsDone(List<CaseHistoryStep> recorded) {
    Map<String, CaseHistoryStep> latest = new LinkedHashMap<>();
    Set<String> open = new HashSet<>();
    for (CaseHistoryStep step : recorded) {
      if (step.getTaskKey() == null || CaseHistoryStep.CANCELLED.equals(step.getStatus())) {
        continue;
      }
      latest.put(step.getTaskKey(), step);
      if (CaseHistoryStep.OPEN.equals(step.getStatus())) {
        open.add(step.getTaskKey());
      }
    }
    int done = 0;
    for (Map.Entry<String, CaseHistoryStep> task : latest.entrySet()) {
      if (open.contains(task.getKey())) {
        break;
      }
      if (!SEND_BACK.equals(task.getValue().getOutcome())) {
        done++;
      }
    }
    return done;
  }

  /** Null once the applicant has resubmitted, although the data keeps the reason. */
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

  /** As the registry gave them at the start; null for a self-started case. */
  private static JsonNode ownerContacts(CaseHistory c, ObjectNode data) {
    if (c.getAssistedBy() == null) {
      return null;
    }
    JsonNode contacts = data.path("personSnapshot").path("contacts");
    return contacts.isArray() ? contacts : null;
  }

  /** Null when absent, blank or not a plain value. */
  static String text(JsonNode value) {
    if (value == null || !value.isValueNode() || value.isNull()) {
      return null;
    }
    String text = value.asString().trim();
    return text.isEmpty() ? null : text;
  }
}
