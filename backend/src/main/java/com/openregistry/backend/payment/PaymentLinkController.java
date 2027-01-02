package com.openregistry.backend.payment;

import com.openregistry.backend.engine.EngineClient;
import com.openregistry.backend.engine.EngineClient.ProcessInstanceRef;
import com.openregistry.backend.links.CapabilityLinkVerifier;
import com.openregistry.backend.security.CaseAccessService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Gives applicants the payment link of their own case, so the portal does not need the email. */
@RestController
@RequestMapping("/api/cases")
@Tag(name = "Cases")
public class PaymentLinkController {

  private final CaseAccessService caseAccessService;
  private final EngineClient engineClient;
  private final CapabilityLinkVerifier capabilityLinkVerifier;

  private final FeeSchedule feeSchedule;

  public PaymentLinkController(
      CaseAccessService caseAccessService,
      EngineClient engineClient,
      CapabilityLinkVerifier capabilityLinkVerifier,
      FeeSchedule feeSchedule) {
    this.caseAccessService = caseAccessService;
    this.engineClient = engineClient;
    this.capabilityLinkVerifier = capabilityLinkVerifier;
    this.feeSchedule = feeSchedule;
  }

  @GetMapping("/{processInstanceId}/payment-link")
  @Operation(
      summary = "Get the payment link of a case",
      description =
          "The path of the state fee's payment page for a case the caller "
              + "started and that waits for its fee. The token in it is the one "
              + "/api/public/payments/{token} takes.")
  @ApiResponse(
      responseCode = "200",
      description = "The payment page's path.",
      content = @Content(schema = @Schema(implementation = PaymentLink.class)))
  @ApiResponse(responseCode = "404", description = "No payable case of the caller's.")
  public ResponseEntity<?> paymentLink(@PathVariable String processInstanceId) {
    if (!caseAccessService.isCaseStarter(processInstanceId)) {
      return notFound();
    }
    ProcessInstanceRef instance = engineClient.findActiveById(processInstanceId);
    if (instance == null || !feeSchedule.isDue(instance)) {
      return notFound();
    }
    return ResponseEntity.ok(
        new PaymentLink("/pay/" + capabilityLinkVerifier.mintPayment(processInstanceId)));
  }

  private static ResponseEntity<?> notFound() {
    return ResponseEntity.status(HttpStatus.NOT_FOUND)
        .body(new PaymentController.ErrorResponse("not_found", "No payable case found."));
  }

  public record PaymentLink(String path) {}
}
