package com.openregistry.backend.cases;

import com.openregistry.backend.casehistory.CaseHistory;
import com.openregistry.backend.casehistory.CaseHistoryReader;
import com.openregistry.backend.casehistory.CaseViews.CaseHistoryView;
import com.openregistry.backend.errors.ApiError;
import com.openregistry.backend.security.CaseAccessService;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/**
 * Keyword search over the case history records, the backend half of the {@code search_cases} MCP
 * tool. Deliberately not semantic: it narrows by exact {@code service} (process definition key) and
 * {@code status} ({@code running}, {@code completed}, {@code cancelled}), matches keywords in the
 * case number, service and case data, and ranks by keyword overlap; the AI client reading the
 * returned summaries does the meaning-matching. With no parameters it returns the newest cases.
 *
 * <p>An applicant searches only the cases they started and a reviewer every case; that scope is
 * part of the query, not a filter on its answer.
 */
@RestController
@RequestMapping("/api/cases")
public class CaseSearchController {

  private static final int DEFAULT_LIMIT = 20;
  private static final int MAX_LIMIT = 50;
  private static final int MAX_CANDIDATES = 200;
  private static final int MAX_SUMMARY_LENGTH = 4000;
  private static final int MAX_QUERY_TOKENS = 20;

  /** Tokens shorter than this carry no signal ("of", "my", "is") and are ignored. */
  private static final int MIN_TOKEN_LENGTH = 3;

  private static final Pattern NON_ALNUM = Pattern.compile("[^\\p{L}\\p{N}]+");

  private final CaseHistoryReader records;
  private final CaseAccessService caseAccess;

  public CaseSearchController(CaseHistoryReader records, CaseAccessService caseAccess) {
    this.records = records;
    this.caseAccess = caseAccess;
  }

  @GetMapping("/search")
  public ResponseEntity<?> search(
      @RequestParam(name = "q", required = false) String q,
      @RequestParam(name = "service", required = false) String service,
      @RequestParam(name = "status", required = false) String status,
      @RequestParam(name = "limit", required = false) Integer limit) {
    int max = limit == null ? DEFAULT_LIMIT : Math.clamp(limit, 1, MAX_LIMIT);
    String statusFilter = blankToNull(status);
    if (statusFilter != null && !CaseHistoryReader.STATUSES.contains(statusFilter)) {
      return ResponseEntity.badRequest()
          .body(new ApiError("bad_request", "status must be running, completed or cancelled."));
    }
    String me = caseAccess.callerUsername();
    boolean reviewer = caseAccess.isReviewer();
    if (me == null && !reviewer) {
      return ResponseEntity.ok(new SearchResponse(q, 0, List.of()));
    }
    Set<String> queryTokens = tokenize(q);

    List<ScoredCase> candidates = new ArrayList<>();
    for (CaseHistory record :
        records.search(
            reviewer ? null : me,
            blankToNull(service),
            statusFilter,
            queryTokens,
            MAX_CANDIDATES)) {
      int matched = 0;
      if (!queryTokens.isEmpty()) {
        Set<String> tokens =
            tokenize(
                record.getCaseNumber() + " " + record.getServiceKey() + " " + record.getData());
        tokens.retainAll(queryTokens);
        matched = tokens.size();
      }
      candidates.add(new ScoredCase(record.getProcessInstanceId(), record.getUpdatedAt(), matched));
    }
    // The query answers newest first; a stable sort on match count keeps recency as tiebreaker.
    candidates.sort(Comparator.comparingInt(ScoredCase::matched).reversed());

    List<CaseHit> hits = new ArrayList<>();
    for (ScoredCase candidate : candidates.subList(0, Math.min(max, candidates.size()))) {
      records
          .history(candidate.processInstanceId())
          .ifPresent(h -> hits.add(toHit(h, candidate.updatedAt())));
    }
    return ResponseEntity.ok(new SearchResponse(q, hits.size(), hits));
  }

  /** Lower-case letter and digit runs only, so a token never carries a LIKE wildcard. */
  private static Set<String> tokenize(String text) {
    Set<String> tokens = new LinkedHashSet<>();
    if (text == null || text.isBlank()) return tokens;
    for (String token : NON_ALNUM.split(text.toLowerCase(Locale.ROOT))) {
      if (token.length() >= MIN_TOKEN_LENGTH && tokens.size() < MAX_QUERY_TOKENS) {
        tokens.add(token);
      }
    }
    return tokens;
  }

  private static CaseHit toHit(CaseHistoryView h, Instant updatedAt) {
    StringBuilder summary = new StringBuilder();
    summary
        .append("Case ")
        .append(h.caseNumber() != null ? h.caseNumber() : h.processInstanceId())
        .append(" of ")
        .append(h.serviceKey())
        .append(", started ")
        .append(h.startedAt())
        .append(", status ")
        .append(h.status());
    if (h.outcome() != null) summary.append(", ended at ").append(h.outcome());
    if (h.openStep() != null)
      summary.append(", waiting at \"").append(h.openStep().name()).append('"');
    if (h.sendBackReason() != null) {
      summary.append(", sent back: ").append(h.sendBackReason());
    }
    summary.append(". Data:");
    for (Map.Entry<String, JsonNode> field : h.data().properties()) {
      JsonNode value = field.getValue();
      summary
          .append(' ')
          .append(field.getKey())
          .append('=')
          .append(value.isValueNode() ? value.asString() : value.toString())
          .append(';');
    }
    String text = summary.toString();
    return new CaseHit(
        h.processInstanceId(),
        h.serviceKey(),
        h.status(),
        text.length() > MAX_SUMMARY_LENGTH ? text.substring(0, MAX_SUMMARY_LENGTH) : text,
        updatedAt);
  }

  private static String blankToNull(String s) {
    return s == null || s.isBlank() ? null : s;
  }

  private record ScoredCase(String processInstanceId, Instant updatedAt, int matched) {}

  public record CaseHit(
      String processInstanceId, String service, String status, String summary, Instant updatedAt) {}

  public record SearchResponse(String query, int count, List<CaseHit> results) {}
}
