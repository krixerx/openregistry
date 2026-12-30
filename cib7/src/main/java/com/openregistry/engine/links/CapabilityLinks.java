package com.openregistry.engine.links;

import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.cibseven.bpm.engine.delegate.DelegateExecution;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The bean {@code links}: signs the tokens of the links in emails (docs/security.md rule 3). The
 * backend's {@code CapabilityLinkVerifier} reads the same format, and both have the same test
 * vector.
 */
@Component("links")
public class CapabilityLinks {

  private static final java.util.regex.Pattern CONSENT_PURPOSE =
      java.util.regex.Pattern.compile("^[a-z][a-z0-9-]{0,62}$");
  public static final String PURPOSE_PAYMENT = "payment";
  public static final String PURPOSE_INVOICE = "invoice";
  public static final String APPLICANT_PARTY = "applicant";
  public static final String ROUND_VARIABLE = "consentRound";

  private static final Pattern SAFE_FIELD = Pattern.compile("[A-Za-z0-9_-]{1,64}");
  private static final String HMAC = "HmacSHA256";

  private final byte[] secret;
  private final Duration consentTtl;
  private final Duration paymentTtl;
  private final Duration invoiceTtl;
  private final Clock clock;

  @Autowired
  public CapabilityLinks(
      @Value("${app.links.secret}") String secret,
      @Value("${app.links.consent-ttl:P14D}") Duration consentTtl,
      @Value("${app.links.payment-ttl:P30D}") Duration paymentTtl,
      @Value("${app.links.invoice-ttl:P30D}") Duration invoiceTtl) {
    this(secret, consentTtl, paymentTtl, invoiceTtl, Clock.systemUTC());
  }

  public CapabilityLinks(
      String secret, Duration consentTtl, Duration paymentTtl, Duration invoiceTtl, Clock clock) {
    if (secret == null || secret.isEmpty()) {
      throw new IllegalStateException("app.links.secret (LINK_SIGNING_SECRET) must be set");
    }
    this.secret = secret.getBytes(StandardCharsets.UTF_8);
    this.consentTtl = consentTtl;
    this.paymentTtl = paymentTtl;
    this.invoiceTtl = invoiceTtl;
    this.clock = clock;
  }

  /** Always round 0: a resubmission does not replace the payment link. */
  public String payment(DelegateExecution execution) {
    long expiresAt = clock.instant().plus(paymentTtl).getEpochSecond();
    return mint(execution.getProcessInstanceId(), APPLICANT_PARTY, PURPOSE_PAYMENT, 0L, expiresAt);
  }

  /** Still works after the fee is paid, unlike the payment link. */
  public String invoice(DelegateExecution execution) {
    long expiresAt = clock.instant().plus(invoiceTtl).getEpochSecond();
    return mint(execution.getProcessInstanceId(), APPLICANT_PARTY, PURPOSE_INVOICE, 0L, expiresAt);
  }

  /**
   * For the current round only. The backend refuses a purpose it does not serve, so only its shape
   * is checked here.
   */
  public String consent(DelegateExecution execution, String purpose, String partyId) {
    if (purpose == null
        || !CONSENT_PURPOSE.matcher(purpose).matches()
        || PURPOSE_PAYMENT.equals(purpose)
        || PURPOSE_INVOICE.equals(purpose)) {
      throw new IllegalArgumentException("Not a consent purpose: " + purpose);
    }
    Object round = execution.getVariable(ROUND_VARIABLE);
    if (!(round instanceof Number number)) {
      throw new IllegalStateException(
          "consentRound is not set; ConsentPartiesListener must run before links are minted");
    }
    long expiresAt = clock.instant().plus(consentTtl).getEpochSecond();
    return mint(execution.getProcessInstanceId(), partyId, purpose, number.longValue(), expiresAt);
  }

  /** Public for the test vector shared with the backend. */
  public String mint(
      String processInstanceId, String partyId, String purpose, long round, long expiresAt) {
    requireSafe("processInstanceId", processInstanceId);
    requireSafe("partyId", partyId);
    requireSafe("purpose", purpose);
    String payload =
        processInstanceId + "|" + partyId + "|" + purpose + "|" + round + "|" + expiresAt;
    Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
    String encodedPayload = b64.encodeToString(payload.getBytes(StandardCharsets.UTF_8));
    return encodedPayload + "." + b64.encodeToString(hmac(encodedPayload));
  }

  private byte[] hmac(String encodedPayload) {
    try {
      Mac mac = Mac.getInstance(HMAC);
      mac.init(new SecretKeySpec(secret, HMAC));
      return mac.doFinal(encodedPayload.getBytes(StandardCharsets.US_ASCII));
    } catch (NoSuchAlgorithmException | InvalidKeyException e) {
      throw new IllegalStateException("HMAC-SHA256 unavailable", e);
    }
  }

  private static void requireSafe(String field, String value) {
    if (value == null || !SAFE_FIELD.matcher(value).matches()) {
      throw new IllegalArgumentException(field + " has an unexpected format");
    }
  }
}
