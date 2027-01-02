package com.openregistry.backend.consent;

import com.openregistry.backend.casehistory.CaseLock;
import com.openregistry.backend.engine.EngineClient;
import com.openregistry.backend.forms.RegistryClient;
import com.openregistry.backend.links.CapabilityLinkVerifier;
import com.openregistry.backend.links.CapabilityLinkVerifier.CapabilityLink;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Shows and signs a co-signing round. Only the verified token says who acts, never anything the
 * browser wrote (docs/security.md rule 3).
 */
public final class ConsentFlow {

  /** The engine approves the applicant on every submission. */
  public static final String APPLICANT = "applicant";

  /**
   * With a {@code record}, names come from the case record and the parties variable holds only
   * party ids.
   */
  public record Config(
      String processKey,
      String purpose,
      String firstNameVariable,
      String lastNameVariable,
      String partiesVariable,
      String confirmationsVariable,
      String rejectedVariable,
      String sentVariable,
      String signatureMessage,
      String sendMessage,
      String rejectionPrefix,
      String rejectionVerb,
      String record) {}

  /** As another party may see it. */
  public record Party(
      String partyId,
      String name,
      boolean isApplicant,
      String status,
      String signedAt,
      String reason) {}

  public record Snapshot(
      String processInstanceId,
      String applicantName,
      Party current,
      List<Party> parties,
      String state,
      String rejectedBy,
      String rejectionReason) {}

  public record Refusal(int httpStatus, String code, String message) {}

  public record Outcome(Snapshot snapshot, Refusal refusal) {
    static Outcome ok(Snapshot snapshot) {
      return new Outcome(snapshot, null);
    }

    static Outcome refused(int status, String code, String message) {
      return new Outcome(null, new Refusal(status, code, message));
    }
  }

  public record Messages(
      String unknownLink,
      String alreadyRejected,
      String alreadySent,
      String alreadySigned,
      String notWaiting,
      String rejectedBack,
      String notReady,
      String notWaitingForSend) {}

  private final Config config;
  private final Messages messages;
  private final EngineClient engineClient;
  private final CapabilityLinkVerifier capabilityLinkVerifier;
  private final RegistryClient registryClient;
  private final CaseLock caseLock;
  private final ObjectMapper objectMapper = new ObjectMapper();

  public ConsentFlow(
      Config config,
      Messages messages,
      EngineClient engineClient,
      CapabilityLinkVerifier capabilityLinkVerifier,
      RegistryClient registryClient,
      CaseLock caseLock) {
    this.config = config;
    this.messages = messages;
    this.engineClient = engineClient;
    this.capabilityLinkVerifier = capabilityLinkVerifier;
    this.registryClient = registryClient;
    this.caseLock = caseLock;
  }

  public Outcome status(String token) {
    Optional<Context> ctx = resolve(token);
    if (ctx.isEmpty()) {
      return unknown();
    }
    return Outcome.ok(snapshot(ctx.get()));
  }

  /**
   * The decision goes in the message that ends the party's wait, so the engine stores both or
   * neither. All parties share one map, hence the lock.
   */
  public Outcome sign(String token, String decision, String reason) {
    return resolve(token)
        .map(
            ctx ->
                caseLock.hold(
                    ctx.link().processInstanceId(), () -> signLocked(token, decision, reason)))
        .orElseGet(this::unknown);
  }

  private Outcome signLocked(String token, String decision, String reason) {
    Optional<Context> resolved = resolve(token);
    if (resolved.isEmpty()) {
      return unknown();
    }
    Context ctx = resolved.get();
    if (APPLICANT.equals(ctx.link().partyId())) {
      return Outcome.refused(
          409, "applicant_auto_confirmed", "The applicant's signature is recorded automatically.");
    }
    String pi = ctx.link().processInstanceId();
    if (Boolean.TRUE.equals(engineClient.getBooleanVariable(pi, config.rejectedVariable()))) {
      return Outcome.refused(409, "already_rejected", messages.alreadyRejected());
    }
    if (Boolean.TRUE.equals(engineClient.getBooleanVariable(pi, config.sentVariable()))) {
      return Outcome.refused(409, "already_sent", messages.alreadySent());
    }
    ObjectNode confirmations = ctx.confirmations();
    if (confirmations.has(ctx.link().partyId())) {
      return Outcome.refused(409, "already_signed", messages.alreadySigned());
    }

    ObjectNode entry = objectMapper.createObjectNode();
    entry.put("status", "approve".equals(decision) ? "approved" : "rejected");
    entry.put("signedAt", Instant.now().toString());
    if (reason != null && !reason.isBlank()) {
      entry.put("reason", reason.trim());
    }
    confirmations.set(ctx.link().partyId(), entry);
    Map<String, Object> variables = new HashMap<>();
    variables.put(config.confirmationsVariable(), confirmations);

    if ("reject".equals(decision)) {
      // The variable ends the whole round; the correlation key only picks whose wait ends.
      variables.put(config.rejectedVariable(), true);
      // No name: it is personal data, and this is an engine variable.
      variables.put(
          "sendBackReason",
          config.rejectionPrefix() + " " + config.rejectionVerb() + ": " + reason.trim());
    }

    boolean correlated =
        engineClient.correlateMessage(
            config.signatureMessage(), pi, Map.of("partyId", ctx.link().partyId()), variables);
    if (!correlated) {
      return Outcome.refused(409, "not_waiting", messages.notWaiting());
    }
    return Outcome.ok(snapshot(reload(ctx)));
  }

  public Outcome send(String token) {
    Optional<Context> resolved = resolve(token);
    if (resolved.isEmpty()) {
      return unknown();
    }
    Context ctx = resolved.get();
    String pi = ctx.link().processInstanceId();
    if (Boolean.TRUE.equals(engineClient.getBooleanVariable(pi, config.sentVariable()))) {
      return Outcome.refused(409, "already_sent", messages.alreadySent());
    }
    if (Boolean.TRUE.equals(engineClient.getBooleanVariable(pi, config.rejectedVariable()))) {
      return Outcome.refused(409, "already_rejected", messages.rejectedBack());
    }
    if (!"ready_to_send".equals(snapshot(ctx).state())) {
      return Outcome.refused(409, "not_ready", messages.notReady());
    }
    boolean correlated =
        engineClient.correlateMessage(
            config.sendMessage(), pi, Map.of(), Map.of(config.sentVariable(), true));
    if (!correlated) {
      return Outcome.refused(409, "not_waiting", messages.notWaitingForSend());
    }
    return Outcome.ok(snapshot(reload(ctx)));
  }

  private record Context(
      CapabilityLink link,
      String applicantName,
      JsonNode parties,
      Map<String, String> names,
      ObjectNode confirmations,
      String partyName) {}

  private Outcome unknown() {
    return Outcome.refused(404, "unknown_token", messages.unknownLink());
  }

  /** A party no longer on the case is treated like an invalid link. */
  private Optional<Context> resolve(String token) {
    Optional<CapabilityLink> link =
        capabilityLinkVerifier.verifyConsent(token, config.purpose(), config.processKey());
    if (link.isEmpty()) {
      return Optional.empty();
    }
    Context ctx = load(link.get());
    return ctx.partyName() == null ? Optional.empty() : Optional.of(ctx);
  }

  private Context reload(Context ctx) {
    return load(ctx.link());
  }

  private Context load(CapabilityLink link) {
    String pi = link.processInstanceId();
    JsonNode parties = engineClient.getJsonVariable(pi, config.partiesVariable());
    String applicantName;
    JsonNode named;
    if (config.record() != null) {
      ObjectNode row =
          registryClient.get(config.record(), pi).orElseGet(objectMapper::createObjectNode);
      applicantName =
          (row.path(config.firstNameVariable()).asString("")
                  + " "
                  + row.path(config.lastNameVariable()).asString(""))
              .trim();
      named = row.get(config.partiesVariable());
    } else {
      applicantName =
          (Objects.toString(engineClient.getStringVariable(pi, config.firstNameVariable()), "")
                  + " "
                  + Objects.toString(
                      engineClient.getStringVariable(pi, config.lastNameVariable()), ""))
              .trim();
      named = parties;
    }
    Map<String, String> names = new HashMap<>();
    if (named != null && named.isArray()) {
      for (JsonNode party : named) {
        names.put(party.path("partyId").asText(""), party.path("name").asText(""));
      }
    }
    JsonNode rawConfirmations = engineClient.getJsonVariable(pi, config.confirmationsVariable());
    ObjectNode confirmations =
        rawConfirmations instanceof ObjectNode obj ? obj : objectMapper.createObjectNode();
    String partyName = null;
    if (APPLICANT.equals(link.partyId())) {
      partyName = applicantName;
    } else if (parties != null && parties.isArray()) {
      for (JsonNode party : parties) {
        if (link.partyId().equals(party.path("partyId").asText(null))) {
          partyName = names.getOrDefault(link.partyId(), "");
        }
      }
    }
    return new Context(link, applicantName, parties, names, confirmations, partyName);
  }

  private Snapshot snapshot(Context ctx) {
    String pi = ctx.link().processInstanceId();
    List<Party> parties = new ArrayList<>();
    parties.add(party(APPLICANT, ctx.applicantName(), true, ctx.confirmations()));
    if (ctx.parties() != null && ctx.parties().isArray()) {
      for (JsonNode p : ctx.parties()) {
        parties.add(
            party(
                p.path("partyId").asText(""),
                ctx.names().getOrDefault(p.path("partyId").asText(""), ""),
                false,
                ctx.confirmations()));
      }
    }
    boolean allApproved = parties.stream().allMatch(p -> "approved".equals(p.status()));
    String state;
    if (Boolean.TRUE.equals(engineClient.getBooleanVariable(pi, config.rejectedVariable()))) {
      state = "rejected";
    } else if (Boolean.TRUE.equals(engineClient.getBooleanVariable(pi, config.sentVariable()))) {
      state = "sent";
    } else if (allApproved) {
      state = "ready_to_send";
    } else {
      state = "pending";
    }
    Party current =
        parties.stream()
            .filter(p -> p.partyId().equals(ctx.link().partyId()))
            .findFirst()
            .orElse(null);
    Party rejecter =
        parties.stream().filter(p -> "rejected".equals(p.status())).findFirst().orElse(null);
    return new Snapshot(
        pi,
        ctx.applicantName(),
        current,
        parties,
        state,
        rejecter != null ? rejecter.name() : null,
        rejecter != null ? rejecter.reason() : null);
  }

  private static Party party(
      String partyId, String name, boolean isApplicant, ObjectNode confirmations) {
    String status = "pending";
    String signedAt = null;
    String reason = null;
    JsonNode entry = confirmations.get(partyId);
    if (entry != null) {
      if (entry.hasNonNull("status")) status = entry.get("status").asText();
      if (entry.hasNonNull("signedAt")) signedAt = entry.get("signedAt").asText();
      if (entry.hasNonNull("reason")) reason = entry.get("reason").asText();
    }
    return new Party(partyId, name, isApplicant, status, signedAt, reason);
  }
}
