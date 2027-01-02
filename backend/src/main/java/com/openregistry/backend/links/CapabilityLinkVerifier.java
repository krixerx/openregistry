package com.openregistry.backend.links;

import com.openregistry.backend.engine.EngineClient;
import com.openregistry.backend.engine.EngineClient.ProcessInstanceRef;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.Optional;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Checks the tokens the engine signs into links, and signs the applicant's own payment link
 * (docs/security.md rule 3). Every failure gives the same empty answer.
 */
@Component
public class CapabilityLinkVerifier {

  /** The engine replaces it on every resubmission. */
  public static final String ROUND_VARIABLE = "consentRound";

  private static final String HMAC = "HmacSHA256";
  private static final Pattern SEGMENT = Pattern.compile("[A-Za-z0-9_-]{1,512}");
  private static final Pattern FIELD = Pattern.compile("[A-Za-z0-9_-]{1,64}");

  private final byte[] secret;
  private final EngineClient engineClient;
  private final Clock clock;
  private Duration paymentTtl = Duration.ofDays(30);

  @Autowired
  public CapabilityLinkVerifier(
      @Value("${app.links.secret}") String secret,
      @Value("${app.links.payment-ttl:P30D}") Duration paymentTtl,
      EngineClient engineClient) {
    this(secret, engineClient, Clock.systemUTC());
    this.paymentTtl = paymentTtl;
  }

  public CapabilityLinkVerifier(String secret, EngineClient engineClient, Clock clock) {
    if (secret == null || secret.isEmpty()) {
      throw new IllegalStateException("app.links.secret (LINK_SIGNING_SECRET) must be set");
    }
    this.secret = secret.getBytes(StandardCharsets.UTF_8);
    this.engineClient = engineClient;
    this.clock = clock;
  }

  public record CapabilityLink(
      String processInstanceId, String partyId, String purpose, long round, long expiresAt) {}

  /** Without the round, which only {@link #verifyConsent} checks. */
  public Optional<CapabilityLink> verifySignature(String token, String expectedPurpose) {
    if (token == null) {
      return Optional.empty();
    }
    int dot = token.indexOf('.');
    if (dot < 0 || dot != token.lastIndexOf('.')) {
      return Optional.empty();
    }
    String encodedPayload = token.substring(0, dot);
    String encodedSignature = token.substring(dot + 1);
    if (!SEGMENT.matcher(encodedPayload).matches()
        || !SEGMENT.matcher(encodedSignature).matches()) {
      return Optional.empty();
    }
    byte[] provided;
    try {
      provided = Base64.getUrlDecoder().decode(encodedSignature);
    } catch (IllegalArgumentException e) {
      return Optional.empty();
    }
    if (!MessageDigest.isEqual(hmac(encodedPayload), provided)) {
      return Optional.empty();
    }
    CapabilityLink link = parsePayload(encodedPayload);
    if (link == null
        || !link.purpose().equals(expectedPurpose)
        || link.expiresAt() <= clock.instant().getEpochSecond()) {
      return Optional.empty();
    }
    return Optional.of(link);
  }

  /** Also needs a running case of {@code processKey} and its current round. */
  public Optional<CapabilityLink> verifyConsent(
      String token, String expectedPurpose, String processKey) {
    Optional<CapabilityLink> verified = verifySignature(token, expectedPurpose);
    if (verified.isEmpty()) {
      return Optional.empty();
    }
    CapabilityLink link = verified.get();
    ProcessInstanceRef instance = engineClient.findActiveById(link.processInstanceId());
    if (instance == null || !processKey.equals(instance.definitionKey())) {
      return Optional.empty();
    }
    Object round = engineClient.getRawVariable(link.processInstanceId(), ROUND_VARIABLE);
    if (!(round instanceof Number current) || current.longValue() != link.round()) {
      return Optional.empty();
    }
    return verified;
  }

  public String mintPayment(String processInstanceId) {
    if (!FIELD.matcher(processInstanceId).matches()) {
      throw new IllegalArgumentException("unexpected process instance id format");
    }
    long expiresAt = clock.instant().plus(paymentTtl).getEpochSecond();
    String payload = processInstanceId + "|applicant|payment|0|" + expiresAt;
    Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
    String encoded = b64.encodeToString(payload.getBytes(StandardCharsets.UTF_8));
    return encoded + "." + b64.encodeToString(hmac(encoded));
  }

  private static CapabilityLink parsePayload(String encodedPayload) {
    String payload;
    try {
      payload = new String(Base64.getUrlDecoder().decode(encodedPayload), StandardCharsets.UTF_8);
    } catch (IllegalArgumentException e) {
      return null;
    }
    String[] parts = payload.split("\\|", -1);
    if (parts.length != 5
        || !FIELD.matcher(parts[0]).matches()
        || !FIELD.matcher(parts[1]).matches()
        || !FIELD.matcher(parts[2]).matches()) {
      return null;
    }
    try {
      return new CapabilityLink(
          parts[0], parts[1], parts[2], Long.parseLong(parts[3]), Long.parseLong(parts[4]));
    } catch (NumberFormatException e) {
      return null;
    }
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
}
