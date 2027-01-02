package com.openregistry.backend.consent;

import com.openregistry.backend.casehistory.CaseLock;
import com.openregistry.backend.consent.ConsentCatalog.Descriptor;
import com.openregistry.backend.consent.ConsentCatalog.Detail;
import com.openregistry.backend.consent.ConsentCatalog.DocumentRef;
import com.openregistry.backend.consent.ConsentFlow.Outcome;
import com.openregistry.backend.consent.ConsentFlow.Party;
import com.openregistry.backend.consent.ConsentFlow.Snapshot;
import com.openregistry.backend.documents.DocumentServiceClient;
import com.openregistry.backend.documents.StoredDocument;
import com.openregistry.backend.engine.EngineClient;
import com.openregistry.backend.forms.RegistryClient;
import com.openregistry.backend.forms.RegistryException;
import com.openregistry.backend.links.CapabilityLinkVerifier;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The co-signing page of every purpose, without a login: the token in the path is the credential
 * (docs/security.md rules 3 and 6).
 */
@RestController
@RequestMapping("/api/public/consent/{purpose}/{token}")
@Tag(name = "Co-signing")
public class ConsentController {

  /** An engine String variable holds at most 4000 characters. */
  static final int MAX_REASON_LENGTH = 1000;

  private final ConsentCatalog consentCatalog;
  private final EngineClient engineClient;
  private final CapabilityLinkVerifier capabilityLinkVerifier;
  private final DocumentServiceClient documentServiceClient;
  private final RegistryClient registryClient;
  private final CaseLock caseLock;
  private final Map<String, ConsentFlow> flows = new ConcurrentHashMap<>();

  public ConsentController(
      ConsentCatalog consentCatalog,
      EngineClient engineClient,
      CapabilityLinkVerifier capabilityLinkVerifier,
      DocumentServiceClient documentServiceClient,
      RegistryClient registryClient,
      CaseLock caseLock) {
    this.caseLock = caseLock;
    this.consentCatalog = consentCatalog;
    this.registryClient = registryClient;
    this.engineClient = engineClient;
    this.capabilityLinkVerifier = capabilityLinkVerifier;
    this.documentServiceClient = documentServiceClient;
  }

  @GetMapping("/status")
  @Operation(
      summary = "Read a co-signing request",
      description =
          "What the co-signer is asked to sign: the case details and documents "
              + "the service declares, and every party's name and state. Anonymous; "
              + "the token from the link is the permission and names the party.")
  @ApiResponse(
      responseCode = "200",
      description = "The request and its parties.",
      content = @Content(schema = @Schema(implementation = ConsentStatus.class)))
  @ApiResponse(
      responseCode = "404",
      description = "The link is unknown or has expired (unknown_token).")
  @ApiResponse(
      responseCode = "503",
      description = "The case cannot be read right now (unavailable); try again.")
  public ResponseEntity<?> status(
      @Parameter(description = "The co-signing purpose from the link, such as owner or founder.")
          @PathVariable
          String purpose,
      @Parameter(description = "The token from the co-signing link.") @PathVariable String token) {
    return descriptor(purpose)
        .<ResponseEntity<?>>map(d -> respond(d, flow(d).status(token), false))
        .orElseGet(ConsentController::unknownPurpose);
  }

  @PostMapping
  @Operation(
      summary = "Approve or reject a co-signing request",
      description = "Records the link's party's decision: approve, or reject with a reason.")
  @ApiResponse(
      responseCode = "200",
      description = "The request after the decision.",
      content = @Content(schema = @Schema(implementation = ConsentStatus.class)))
  @ApiResponse(
      responseCode = "400",
      description =
          "The decision is missing or not approve or reject, or a rejection has "
              + "no reason or one over 1000 characters (bad_request).")
  @ApiResponse(
      responseCode = "404",
      description = "The link is unknown or has expired (unknown_token).")
  @ApiResponse(
      responseCode = "409",
      description =
          "The party has decided already, or the request is closed "
              + "(already_signed, already_rejected, already_sent, "
              + "applicant_auto_confirmed, not_waiting).")
  @ApiResponse(
      responseCode = "503",
      description =
          "The case cannot be read right now (unavailable) or too many decisions are "
              + "being stored (case_busy); try again.")
  public ResponseEntity<?> sign(
      @Parameter(description = "The co-signing purpose from the link, such as owner or founder.")
          @PathVariable
          String purpose,
      @Parameter(description = "The token from the co-signing link.") @PathVariable String token,
      @RequestBody SignRequest req) {
    Optional<Descriptor> descriptor = descriptor(purpose);
    if (descriptor.isEmpty()) {
      return unknownPurpose();
    }
    if (req == null || req.decision() == null) {
      return badRequest("Decision is required.");
    }
    String decision = req.decision().toLowerCase();
    if (!"approve".equals(decision) && !"reject".equals(decision)) {
      return badRequest("Decision must be 'approve' or 'reject'.");
    }
    if ("reject".equals(decision) && (req.reason() == null || req.reason().isBlank())) {
      return badRequest("A reason is required when rejecting.");
    }
    if (req.reason() != null && req.reason().length() > MAX_REASON_LENGTH) {
      return badRequest("The reason may have at most " + MAX_REASON_LENGTH + " characters.");
    }
    Descriptor d = descriptor.get();
    return respond(d, flow(d).sign(token, decision, req.reason()), true);
  }

  @PostMapping("/send")
  @Operation(
      summary = "Send a fully signed request on",
      description =
          "Once every party approved, sends the application on for review. Any "
              + "party's link may send it.")
  @ApiResponse(
      responseCode = "200",
      description = "The request after sending.",
      content = @Content(schema = @Schema(implementation = ConsentStatus.class)))
  @ApiResponse(
      responseCode = "404",
      description = "The link is unknown or has expired (unknown_token).")
  @ApiResponse(
      responseCode = "409",
      description =
          "Not every party approved yet, or it was sent or rejected already "
              + "(not_ready, already_sent, already_rejected, not_waiting).")
  @ApiResponse(
      responseCode = "503",
      description = "The case cannot be read right now (unavailable); try again.")
  public ResponseEntity<?> send(
      @Parameter(description = "The co-signing purpose from the link, such as owner or founder.")
          @PathVariable
          String purpose,
      @Parameter(description = "The token from the co-signing link.") @PathVariable String token) {
    return descriptor(purpose)
        .<ResponseEntity<?>>map(d -> respond(d, flow(d).send(token), true))
        .orElseGet(ConsentController::unknownPurpose);
  }

  @GetMapping("/documents/{name}/download-url")
  @Operation(
      summary = "Get a download URL for a co-signing document",
      description =
          "A presigned URL, valid for 60 seconds, to one of the documents the "
              + "request declares, by its name in the status answer's documents.")
  @ApiResponse(
      responseCode = "200",
      description = "Where to download.",
      content =
          @Content(schema = @Schema(implementation = DocumentServiceClient.DownloadUrl.class)))
  @ApiResponse(
      responseCode = "404",
      description =
          "The link is unknown or has expired (unknown_token), or no such "
              + "document is on file (not_found).")
  @ApiResponse(
      responseCode = "503",
      description = "The case cannot be read right now (unavailable); try again.")
  public ResponseEntity<?> documentDownloadUrl(
      @Parameter(description = "The co-signing purpose from the link, such as owner or founder.")
          @PathVariable
          String purpose,
      @Parameter(description = "The token from the co-signing link.") @PathVariable String token,
      @Parameter(description = "The document's name in the status answer.") @PathVariable
          String name) {
    Optional<Descriptor> descriptor = descriptor(purpose);
    if (descriptor.isEmpty()) {
      return unknownPurpose();
    }
    Descriptor d = descriptor.get();
    Outcome outcome = flow(d).status(token);
    if (outcome.refusal() != null) {
      return refusal(outcome);
    }
    DocumentRef ref = d.documents().get(name);
    return Optional.ofNullable(ref)
        .flatMap(r -> document(outcome.snapshot().processInstanceId(), r))
        .flatMap(doc -> documentServiceClient.downloadLink(doc.id()))
        .<ResponseEntity<?>>map(ResponseEntity::ok)
        .orElseGet(
            () ->
                ResponseEntity.status(404)
                    .body(new ErrorResponse("not_found", "No such document on file.")));
  }

  private Optional<Descriptor> descriptor(String purpose) {
    return consentCatalog.purpose(purpose);
  }

  private ConsentFlow flow(Descriptor d) {
    return flows.computeIfAbsent(
        d.purpose(),
        p ->
            new ConsentFlow(
                d.config(),
                d.messages(),
                engineClient,
                capabilityLinkVerifier,
                registryClient,
                caseLock));
  }

  /**
   * Before the decision, a document that cannot be read is an error, so nobody signs without seeing
   * it. Once the decision is stored, the answer leaves the document out instead of failing.
   */
  private ResponseEntity<?> respond(Descriptor d, Outcome outcome, boolean decided) {
    if (outcome.refusal() != null) {
      return refusal(outcome);
    }
    Snapshot s = outcome.snapshot();
    String pi = s.processInstanceId();
    Map<String, Object> details = new LinkedHashMap<>();
    if (d.config().record() != null) {
      ObjectNode row = registryClient.get(d.config().record(), pi).orElse(null);
      d.details().forEach((name, detail) -> details.put(name, recordDetail(row, detail)));
    } else {
      d.details().forEach((name, detail) -> details.put(name, detail(pi, detail)));
    }
    Map<String, String> files = new LinkedHashMap<>();
    d.documents()
        .forEach(
            (name, ref) -> {
              try {
                files.put(name, document(pi, ref).map(StoredDocument::filename).orElse(null));
              } catch (ResponseStatusException e) {
                if (!decided) {
                  throw e;
                }
              }
            });
    return ResponseEntity.ok(
        new ConsentStatus(
            pi,
            s.applicantName(),
            s.current(),
            s.parties(),
            s.state(),
            s.rejectedBy(),
            s.rejectionReason(),
            details,
            files));
  }

  private Object detail(String pi, Detail detail) {
    return switch (detail.type()) {
      case STRING -> engineClient.getStringVariable(pi, detail.variable());
      case NUMBER -> number(engineClient.getRawVariable(pi, detail.variable()));
      case NAMES -> names(pi, detail.variable());
    };
  }

  private static Object recordDetail(ObjectNode row, Detail detail) {
    JsonNode value = row == null ? null : row.get(detail.variable());
    if (value == null || value.isNull()) {
      return detail.type() == ConsentCatalog.DetailType.NAMES ? List.of() : null;
    }
    return switch (detail.type()) {
      case STRING -> value.asString("");
      case NUMBER -> value.isNumber() ? value.asDouble() : null;
      case NAMES -> names(value);
    };
  }

  private static Double number(Object raw) {
    if (raw instanceof Number n) {
      return n.doubleValue();
    }
    if (raw instanceof String str) {
      try {
        return Double.valueOf(str.trim());
      } catch (NumberFormatException e) {
        return null;
      }
    }
    return null;
  }

  /** Drops everything else on the rows, such as personal codes: this page is public. */
  private List<Map<String, String>> names(String pi, String variable) {
    JsonNode rows;
    try {
      rows = engineClient.getJsonVariable(pi, variable);
    } catch (IllegalStateException e) {
      return List.of();
    }
    return names(rows);
  }

  private static List<Map<String, String>> names(JsonNode rows) {
    List<Map<String, String>> out = new ArrayList<>();
    if (rows != null && rows.isArray()) {
      for (JsonNode row : rows) {
        String name =
            (row.path("firstName").asText("") + " " + row.path("lastName").asText("")).trim();
        if (!name.isEmpty()) {
          out.add(Map.of("name", name));
        }
      }
    }
    return out;
  }

  private Optional<StoredDocument> document(String pi, DocumentRef ref) {
    String id = engineClient.getStringVariable(pi, ref.variable());
    if (id == null || id.isBlank()) {
      return Optional.empty();
    }
    return documentServiceClient
        .find(id)
        .filter(doc -> pi.equals(doc.caseId()))
        .filter(doc -> ref.category().equals(doc.category()));
  }

  private static ResponseEntity<?> refusal(Outcome outcome) {
    return ResponseEntity.status(outcome.refusal().httpStatus())
        .body(new ErrorResponse(outcome.refusal().code(), outcome.refusal().message()));
  }

  /** Tells nothing about the link. */
  @ExceptionHandler(RegistryException.class)
  public ResponseEntity<?> registryUnavailable(RegistryException e) {
    return ResponseEntity.status(503)
        .body(new ErrorResponse("unavailable", "The case cannot be read right now; try again."));
  }

  /** The same answer as for an unknown link, so nobody learns which purposes exist. */
  private static ResponseEntity<?> unknownPurpose() {
    return ResponseEntity.status(404)
        .body(new ErrorResponse("unknown_token", "This link is unknown or has expired."));
  }

  private static ResponseEntity<?> badRequest(String message) {
    return ResponseEntity.badRequest().body(new ErrorResponse("bad_request", message));
  }

  public record SignRequest(String decision, String reason) {}

  /**
   * Parties have a name and a state, never an email or token. A document is null when none is on
   * file.
   */
  public record ConsentStatus(
      String processInstanceId,
      String applicantName,
      Party current,
      List<Party> parties,
      String state,
      String rejectedBy,
      String rejectionReason,
      @Schema(
              description =
                  "The case details the purpose declares, by name: a string, a number, or a list"
                      + " of {name} entries.",
              additionalProperties = Schema.AdditionalPropertiesValue.TRUE)
          Map<String, Object> details,
      @Schema(
              description =
                  "Each declared document's file name by its name, or null when none is on file.")
          Map<String, String> documents) {}

  public record ErrorResponse(String code, String message) {}
}
