package com.openregistry.backend.payment;

import com.openregistry.backend.casehistory.CaseLock;
import com.openregistry.backend.engine.EngineClient;
import com.openregistry.backend.engine.EngineClient.ProcessInstanceRef;
import com.openregistry.backend.links.CapabilityLinkVerifier;
import com.openregistry.backend.links.CapabilityLinkVerifier.CapabilityLink;
import com.openregistry.backend.payment.FeeSchedule.Charge;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The public payment page behind the link in the email. It can only start a payment, and shows no
 * personal data because a link can be forwarded (docs/security.md rules 3 and 4).
 */
@RestController
@RequestMapping("/api/public/payments")
@Tag(name = "Payments")
public class PaymentController {

  private static final String PURPOSE = "payment";
  private static final SecureRandom RANDOM = new SecureRandom();

  private final EngineClient engineClient;
  private final CapabilityLinkVerifier capabilityLinkVerifier;
  private final FeeSchedule feeSchedule;
  private final PaymentSessionRepository paymentSessionRepository;
  private final PaymentProvider paymentProvider;
  private final CaseLock caseLock;

  public PaymentController(
      EngineClient engineClient,
      CapabilityLinkVerifier capabilityLinkVerifier,
      FeeSchedule feeSchedule,
      PaymentSessionRepository paymentSessionRepository,
      PaymentProvider paymentProvider,
      CaseLock caseLock) {
    this.engineClient = engineClient;
    this.capabilityLinkVerifier = capabilityLinkVerifier;
    this.feeSchedule = feeSchedule;
    this.paymentSessionRepository = paymentSessionRepository;
    this.paymentProvider = paymentProvider;
    this.caseLock = caseLock;
  }

  @GetMapping("/{token}")
  @Operation(
      summary = "Read a state fee",
      description =
          "What the payer needs to recognise the bill: service, recipient, "
              + "amount, reference and whether it is paid. Anonymous; the token from "
              + "the payment link is the permission.")
  @ApiResponse(
      responseCode = "200",
      description = "The fee and its state (pending or paid).",
      content = @Content(schema = @Schema(implementation = PaymentStatus.class)))
  @ApiResponse(
      responseCode = "404",
      description = "The link is unknown or has expired, or no fee is due (unknown_link).")
  public ResponseEntity<?> getStatus(
      @Parameter(description = "The token from the payment link.") @PathVariable String token) {
    Optional<CapabilityLink> link = capabilityLinkVerifier.verifySignature(token, PURPOSE);
    if (link.isEmpty()) {
      return unknown();
    }
    String pi = link.get().processInstanceId();
    Optional<PaymentSession> paid = paidSession(pi);
    Optional<Charge> charge = activeCharge(pi);
    if (charge.isPresent()) {
      boolean isPaid =
          paid.isPresent()
              || Boolean.TRUE.equals(engineClient.getBooleanVariable(pi, "paymentReceived"));
      return ResponseEntity.ok(status(charge.get(), reference(pi), isPaid));
    }
    // The callback may have moved the case on since the reads above.
    ProcessInstanceRef instance = engineClient.findActiveById(pi);
    if (instance != null
        && feeSchedule.isPayable(instance.definitionKey())
        && Boolean.TRUE.equals(engineClient.getBooleanVariable(pi, "paymentReceived"))) {
      Optional<Charge> settled = feeSchedule.chargeFor(instance);
      if (settled.isPresent()) {
        return ResponseEntity.ok(status(settled.get(), reference(pi), true));
      }
    }
    // A paid case may have ended, but its link still works.
    return paid.or(() -> paidSession(pi))
        .<ResponseEntity<?>>map(
            s ->
                ResponseEntity.ok(
                    new PaymentStatus(
                        s.getProcessDefinitionKey(),
                        s.getServiceName(),
                        s.getRecipient(),
                        s.getAmount(),
                        s.getCurrency(),
                        s.getReference(),
                        "paid")))
        .orElseGet(PaymentController::unknown);
  }

  @PostMapping("/{token}/checkout")
  @Operation(
      summary = "Start paying a state fee",
      description =
          "Opens a payment session for the fee and returns the provider page to "
              + "send the payer to. The fee counts as paid only when the provider "
              + "confirms it, never on this call.")
  @ApiResponse(
      responseCode = "200",
      description = "The session and the provider page.",
      content = @Content(schema = @Schema(implementation = CheckoutResponse.class)))
  @ApiResponse(
      responseCode = "404",
      description = "The link is unknown or has expired, or no fee is due (unknown_link).")
  @ApiResponse(
      responseCode = "409",
      description = "The fee is paid already (already_paid) or not due yet (no_fee).")
  @ApiResponse(
      responseCode = "503",
      description = "Too many cases are being changed (case_busy); try again.")
  public ResponseEntity<?> checkout(
      @Parameter(description = "The token from the payment link.") @PathVariable String token) {
    Optional<CapabilityLink> link = capabilityLinkVerifier.verifySignature(token, PURPOSE);
    if (link.isEmpty()) {
      return unknown();
    }
    String pi = link.get().processInstanceId();
    ProcessInstanceRef instance = engineClient.findActiveById(pi);
    if (instance == null || !feeSchedule.isPayable(instance.definitionKey())) {
      return unknown();
    }
    if (paidSession(pi).isPresent()
        || Boolean.TRUE.equals(engineClient.getBooleanVariable(pi, "paymentReceived"))) {
      return alreadyPaid();
    }
    Charge charge =
        feeSchedule.isDue(instance) ? feeSchedule.chargeFor(instance).orElse(null) : null;
    if (charge == null || charge.amount().signum() <= 0) {
      return error(HttpStatus.CONFLICT, "no_fee", "No fee is due for this case yet.");
    }
    Optional<PaymentSession> open = caseLock.hold(pi, () -> openSession(pi, charge));
    if (open.isEmpty()) {
      return alreadyPaid();
    }
    PaymentSession session = open.get();
    String redirectUrl =
        paymentProvider.startCheckout(
            session.getId(),
            session.getReference(),
            session.getAmount(),
            session.getCurrency(),
            session.getRecipient(),
            "/pay/" + token);
    return ResponseEntity.ok(new CheckoutResponse(session.getId(), redirectUrl));
  }

  /**
   * Under the case's lock, so parallel checkouts share one session. Empty when the fee was paid
   * meanwhile.
   */
  private Optional<PaymentSession> openSession(String pi, Charge charge) {
    if (paidSession(pi).isPresent()) {
      return Optional.empty();
    }
    return Optional.of(
        paymentSessionRepository
            .findFirstByProcessInstanceIdAndStatusOrderByCreatedAtDesc(
                pi, PaymentSession.Status.PENDING.name())
            .filter(s -> s.getAmount().compareTo(charge.amount()) == 0)
            .filter(s -> s.getCurrency().equals(charge.currency()))
            .orElseGet(
                () ->
                    paymentSessionRepository.save(
                        new PaymentSession(
                            newSessionId(),
                            pi,
                            charge.processDefinitionKey(),
                            charge.serviceName(),
                            charge.recipient(),
                            charge.amount(),
                            charge.currency(),
                            reference(pi),
                            Instant.now()))));
  }

  private Optional<Charge> activeCharge(String pi) {
    ProcessInstanceRef instance = engineClient.findActiveById(pi);
    if (instance == null || !feeSchedule.isDue(instance)) {
      return Optional.empty();
    }
    return feeSchedule.chargeFor(instance);
  }

  private Optional<PaymentSession> paidSession(String pi) {
    return paymentSessionRepository.findFirstByProcessInstanceIdAndStatusOrderByCreatedAtDesc(
        pi, PaymentSession.Status.PAID.name());
  }

  private static PaymentStatus status(Charge charge, String reference, boolean paid) {
    return new PaymentStatus(
        charge.processDefinitionKey(),
        charge.serviceName(),
        charge.recipient(),
        charge.amount(),
        charge.currency(),
        reference,
        paid ? "paid" : "pending");
  }

  /** The same for every payment of a case, and tells nothing about its id. */
  static String reference(String processInstanceId) {
    try {
      byte[] digest =
          MessageDigest.getInstance("SHA-256")
              .digest(processInstanceId.getBytes(StandardCharsets.UTF_8));
      return "RF" + HexFormat.of().withUpperCase().formatHex(digest, 0, 6);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 unavailable", e);
    }
  }

  private static String newSessionId() {
    byte[] bytes = new byte[16];
    RANDOM.nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  private static ResponseEntity<?> alreadyPaid() {
    return error(HttpStatus.CONFLICT, "already_paid", "This fee has already been paid.");
  }

  private static ResponseEntity<?> unknown() {
    return error(
        HttpStatus.NOT_FOUND, "unknown_link", "This payment link is unknown or has expired.");
  }

  private static ResponseEntity<?> error(HttpStatus status, String code, String message) {
    return ResponseEntity.status(status).body(new ErrorResponse(code, message));
  }

  public record PaymentStatus(
      String processDefinitionKey,
      String serviceName,
      String recipient,
      BigDecimal amount,
      String currency,
      String reference,
      String status) {}

  public record CheckoutResponse(String sessionId, String redirectUrl) {}

  public record ErrorResponse(String code, String message) {}
}
