package com.openregistry.backend.payment;

import com.openregistry.backend.casehistory.CaseHistory;
import com.openregistry.backend.casehistory.CaseHistoryRepository;
import com.openregistry.backend.documents.DocumentServiceClient;
import com.openregistry.backend.documents.DocumentServiceClient.DownloadUrl;
import com.openregistry.backend.documents.StoredDocument;
import com.openregistry.backend.links.CapabilityLinkVerifier;
import com.openregistry.backend.payment.FeeCatalog.Fee;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The state fee invoice behind the link in the email (docs/security.md rule 3). It reads the case
 * history, not the engine, because the link outlives the case.
 */
@RestController
@RequestMapping("/api/public/invoices")
@Tag(name = "Payments")
public class InvoiceController {

  private static final Logger log = LoggerFactory.getLogger(InvoiceController.class);

  private static final String PURPOSE = "invoice";

  private final CapabilityLinkVerifier capabilityLinkVerifier;
  private final CaseHistoryRepository caseHistoryRepository;
  private final FeeCatalog feeCatalog;
  private final DocumentServiceClient documentServiceClient;

  public InvoiceController(
      CapabilityLinkVerifier capabilityLinkVerifier,
      CaseHistoryRepository caseHistoryRepository,
      FeeCatalog feeCatalog,
      DocumentServiceClient documentServiceClient) {
    this.capabilityLinkVerifier = capabilityLinkVerifier;
    this.caseHistoryRepository = caseHistoryRepository;
    this.feeCatalog = feeCatalog;
    this.documentServiceClient = documentServiceClient;
  }

  @GetMapping("/{token}")
  @Operation(
      summary = "Read what an invoice link opens",
      description =
          "The service, the file's name and its date. Anonymous; the token from the invoice link "
              + "is the permission.")
  @ApiResponse(
      responseCode = "200",
      description = "The invoice behind the link.",
      content = @Content(schema = @Schema(implementation = InvoiceInfo.class)))
  @ApiResponse(responseCode = "404", description = "The link is not valid (unknown_link).")
  public ResponseEntity<?> read(
      @Parameter(description = "The token from the invoice link.") @PathVariable String token) {
    return invoice(token)
        .<ResponseEntity<?>>map(
            i ->
                ResponseEntity.ok(
                    new InvoiceInfo(
                        i.fee().process(),
                        i.fee().service(),
                        i.document().filename(),
                        i.document().createdAt())))
        .orElseGet(InvoiceController::unknown);
  }

  @PostMapping("/{token}/download")
  @Operation(
      summary = "Get a download address for an invoice",
      description =
          "An address of the file that works for a minute. A separate call, so that a mail scanner "
              + "which opens the link downloads nothing.")
  @ApiResponse(
      responseCode = "200",
      description = "The address and how many seconds it works.",
      content = @Content(schema = @Schema(implementation = DownloadUrl.class)))
  @ApiResponse(responseCode = "404", description = "The link is not valid (unknown_link).")
  public ResponseEntity<?> download(
      @Parameter(description = "The token from the invoice link.") @PathVariable String token) {
    return invoice(token)
        .flatMap(i -> documentServiceClient.downloadLink(i.document().id()))
        .<ResponseEntity<?>>map(ResponseEntity::ok)
        .orElseGet(InvoiceController::unknown);
  }

  private Optional<Invoice> invoice(String token) {
    return capabilityLinkVerifier
        .verifySignature(token, PURPOSE)
        .flatMap(link -> caseHistoryRepository.findById(link.processInstanceId()))
        .filter(c -> !c.isDeleted())
        .flatMap(this::invoiceOf);
  }

  private Optional<Invoice> invoiceOf(CaseHistory record) {
    return Optional.ofNullable(record.getServiceKey())
        .flatMap(feeCatalog::forProcess)
        .filter(fee -> fee.invoice() != null)
        .flatMap(
            fee ->
                documentServiceClient.ofCases(List.of(record.getProcessInstanceId())).stream()
                    .filter(d -> fee.invoice().equals(d.category()))
                    .findFirst()
                    .map(d -> new Invoice(fee, d)));
  }

  private static ResponseEntity<?> unknown() {
    log.warn("Refused an invoice link: it is unknown or expired, or its case has no invoice");
    return ResponseEntity.status(HttpStatus.NOT_FOUND)
        .body(
            new PaymentController.ErrorResponse(
                "unknown_link", "This invoice link is unknown or has expired."));
  }

  private record Invoice(Fee fee, StoredDocument document) {}

  public record InvoiceInfo(
      String processDefinitionKey, String serviceName, String filename, Instant createdAt) {}
}
