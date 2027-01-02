package com.openregistry.backend.payment;

import com.openregistry.backend.engine.EngineClient;
import com.openregistry.backend.engine.EngineClient.ProcessInstanceRef;
import com.openregistry.backend.payment.FeeSchedule.Charge;
import java.math.BigDecimal;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Tells the engine the fee before it renders the invoice, so invoice and checkout agree. */
@RestController
@RequestMapping("/api/internal/payments")
public class InternalPaymentController {

  private final EngineClient engineClient;
  private final FeeSchedule feeSchedule;

  public InternalPaymentController(EngineClient engineClient, FeeSchedule feeSchedule) {
    this.engineClient = engineClient;
    this.feeSchedule = feeSchedule;
  }

  public record Quote(
      String service, String recipient, BigDecimal amount, String currency, String version) {}

  @GetMapping("/quote/{processInstanceId}")
  public ResponseEntity<?> quote(@PathVariable String processInstanceId) {
    ProcessInstanceRef instance = engineClient.findActiveById(processInstanceId);
    if (instance == null) {
      return notFound("No active case " + processInstanceId + ".");
    }
    return feeSchedule
        .chargeFor(instance)
        .<ResponseEntity<?>>map(c -> ResponseEntity.ok(quoteOf(c)))
        .orElseGet(() -> notFound("Process " + instance.definitionKey() + " charges no fee."));
  }

  private static Quote quoteOf(Charge charge) {
    return new Quote(
        charge.serviceName(),
        charge.recipient(),
        charge.amount(),
        charge.currency(),
        charge.version());
  }

  private static ResponseEntity<?> notFound(String message) {
    return ResponseEntity.status(HttpStatus.NOT_FOUND)
        .body(new PaymentController.ErrorResponse("not_found", message));
  }
}
