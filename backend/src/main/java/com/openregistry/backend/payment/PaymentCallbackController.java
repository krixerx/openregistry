package com.openregistry.backend.payment;

import com.openregistry.backend.casehistory.CaseLock;
import com.openregistry.backend.engine.EngineClient;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The signed callback of the payment provider, the only way a fee becomes paid (docs/security.md
 * rule 4). A repeated one changes nothing.
 */
@RestController
@RequestMapping("/api/public/payments")
public class PaymentCallbackController {

  static final String PAYMENT_MESSAGE = "PaymentReceived";
  public static final String SIGNATURE_HEADER = "X-Provider-Signature";

  private static final Logger log = LoggerFactory.getLogger(PaymentCallbackController.class);
  private static final String HMAC = "HmacSHA256";

  private final PaymentSessionRepository paymentSessionRepository;
  private final EngineClient engineClient;
  private final CaseLock caseLock;
  private final byte[] secret;
  private final ObjectMapper objectMapper = new ObjectMapper();

  public PaymentCallbackController(
      PaymentSessionRepository paymentSessionRepository,
      EngineClient engineClient,
      CaseLock caseLock,
      @Value("${app.payment.provider-secret}") String secret) {
    if (secret == null || secret.isEmpty()) {
      throw new IllegalStateException(
          "app.payment.provider-secret (PAYMENT_PROVIDER_SECRET) must be set");
    }
    this.paymentSessionRepository = paymentSessionRepository;
    this.engineClient = engineClient;
    this.caseLock = caseLock;
    this.secret = secret.getBytes(StandardCharsets.UTF_8);
  }

  @PostMapping(path = "/callback", consumes = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<?> callback(
      @RequestHeader(value = SIGNATURE_HEADER, required = false) String signature,
      @RequestBody byte[] body) {
    if (!signatureValid(signature, body)) {
      log.warn("Payment callback refused: invalid signature");
      return error(HttpStatus.UNAUTHORIZED, "invalid_signature", "Signature check failed.");
    }
    JsonNode payload;
    try {
      payload = objectMapper.readTree(body);
    } catch (JacksonException e) {
      return error(HttpStatus.BAD_REQUEST, "bad_request", "Body is not JSON.");
    }
    String sessionId = payload.path("sessionId").asText("");
    Optional<PaymentSession> found = paymentSessionRepository.findById(sessionId);
    if (found.isEmpty()) {
      return error(HttpStatus.NOT_FOUND, "unknown_session", "Unknown payment session.");
    }
    return caseLock.hold(
        found.get().getProcessInstanceId(),
        () -> settle(paymentSessionRepository.findById(sessionId).orElseThrow(), payload));
  }

  /**
   * Stores the payment and tells the case in one transaction, so a failed call to the engine leaves
   * the session pending and the provider's repeat works.
   */
  private ResponseEntity<?> settle(PaymentSession session, JsonNode payload) {
    if (!session.getReference().equals(payload.path("reference").asText(""))
        || !amountMatches(session, payload)) {
      log.warn(
          "Payment callback refused for session {}: amount or reference differs", session.getId());
      return error(
          HttpStatus.BAD_REQUEST,
          "amount_mismatch",
          "Reference, amount or currency differ from the payment session.");
    }

    String outcome = payload.path("status").asText("");
    if ("CANCELLED".equals(outcome)) {
      if (session.getStatus() == PaymentSession.Status.PENDING) {
        session.markCancelled();
        paymentSessionRepository.saveAndFlush(session);
      }
      return ResponseEntity.ok(new CallbackResult(session.getStatus().name()));
    }
    if (!"PAID".equals(outcome)) {
      return error(HttpStatus.BAD_REQUEST, "bad_request", "Unknown payment status.");
    }
    if (session.getStatus() == PaymentSession.Status.PAID) {
      return ResponseEntity.ok(new CallbackResult("PAID"));
    }
    if (session.getStatus() != PaymentSession.Status.PENDING) {
      return error(HttpStatus.CONFLICT, "not_pending", "The payment session is not pending.");
    }

    // For a case without a record there is no lock, and a parallel duplicate fails here on the
    // version check.
    session.markPaid(Instant.now());
    paymentSessionRepository.saveAndFlush(session);
    boolean correlated =
        engineClient.correlateMessage(
            PAYMENT_MESSAGE,
            session.getProcessInstanceId(),
            Map.of(),
            Map.of(
                "paymentReceived", true,
                "paymentReference", session.getReference(),
                "paidAmount", session.getAmount().doubleValue()));
    if (!correlated) {
      // The payment is recorded either way; an operator has to look at the case.
      log.warn(
          "Payment {} recorded but case {} was not waiting for PaymentReceived",
          session.getId(),
          session.getProcessInstanceId());
    }
    return ResponseEntity.ok(new CallbackResult("PAID"));
  }

  private boolean signatureValid(String signature, byte[] body) {
    if (signature == null || signature.isBlank()) {
      return false;
    }
    byte[] provided;
    try {
      provided = HexFormat.of().parseHex(signature.trim());
    } catch (IllegalArgumentException e) {
      return false;
    }
    try {
      Mac mac = Mac.getInstance(HMAC);
      mac.init(new SecretKeySpec(secret, HMAC));
      return MessageDigest.isEqual(mac.doFinal(body), provided);
    } catch (NoSuchAlgorithmException | InvalidKeyException e) {
      throw new IllegalStateException("HMAC-SHA256 unavailable", e);
    }
  }

  private static boolean amountMatches(PaymentSession session, JsonNode payload) {
    BigDecimal reported;
    try {
      reported = new BigDecimal(payload.path("amount").asText(""));
    } catch (NumberFormatException e) {
      return false;
    }
    return reported.compareTo(session.getAmount()) == 0
        && session.getCurrency().equals(payload.path("currency").asText(""));
  }

  private static ResponseEntity<?> error(HttpStatus status, String code, String message) {
    return ResponseEntity.status(status).body(new PaymentController.ErrorResponse(code, message));
  }

  public record CallbackResult(String status) {}
}
