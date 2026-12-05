package com.openregistry.backend.casehistory;

import com.openregistry.backend.casehistory.CaseHistoryIngest.Applied;
import com.openregistry.backend.casehistory.CaseHistoryIngest.Gap;
import com.openregistry.backend.errors.ApiError;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * The engine's case event ingest (internal class, {@code X-Internal-Token}). Every refusal or
 * failure is an error status, so the engine keeps the events and sends them again.
 */
@RestController
public class CaseHistoryIngestController {

  private static final Logger log = LoggerFactory.getLogger(CaseHistoryIngestController.class);

  private final CaseHistoryIngest ingest;

  public CaseHistoryIngestController(CaseHistoryIngest ingest) {
    this.ingest = ingest;
  }

  @PostMapping("/api/internal/case-history/events")
  public ResponseEntity<?> events(@RequestBody CaseEventBatch batch) {
    Optional<String> problem = batch.problem();
    if (problem.isPresent()) {
      log.warn("Refused a case event batch: {}", problem.get());
      return ResponseEntity.badRequest().body(new ApiError("bad_request", problem.get()));
    }
    return switch (ingest.apply(batch)) {
      case Applied applied -> {
        log.debug(
            "Case {}: {} events applied, last seq {}.",
            batch.processInstanceId(),
            applied.accepted(),
            applied.lastSeq());
        yield ResponseEntity.ok(new Accepted(applied.accepted(), applied.lastSeq()));
      }
      case Gap gap -> {
        log.warn(
            "Case {}: refused events from seq {}, expected seq {}.",
            batch.processInstanceId(),
            batch.events().getFirst().seq(),
            gap.expectedSeq());
        yield ResponseEntity.status(HttpStatus.CONFLICT)
            .body(
                new SequenceGap(
                    "sequence_gap",
                    "Events must continue from seq " + gap.expectedSeq() + ".",
                    gap.expectedSeq()));
      }
    };
  }

  public record Accepted(int accepted, long lastSeq) {}

  public record SequenceGap(String code, String message, long expectedSeq) {}
}
