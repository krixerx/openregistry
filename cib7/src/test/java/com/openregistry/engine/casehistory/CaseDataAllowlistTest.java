package com.openregistry.engine.casehistory;

import static org.assertj.core.api.Assertions.assertThat;

import com.openregistry.engine.RepoPaths;
import com.openregistry.engine.ReservedBeansPlugin;
import com.openregistry.engine.language.CaseLanguage;
import com.openregistry.engine.owner.CaseOwner;
import com.openregistry.engine.policy.VariablePolicy;
import com.openregistry.engine.policy.VariablePolicyRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The case history's variable allowlist against both services' policies and specs. */
@Tag("pack")
class CaseDataAllowlistTest {

  private static final Set<String> SERVICES = Set.of("vehicleRegistration", "businessRegistration");

  /** Tokens, consent state and configuration of both services that must never leave the engine. */
  private static final List<String> NEVER_IN_HISTORY =
      List.of(
          "initiator",
          "consentRound",
          "partyId",
          "applicantToken",
          "paymentReference",
          "paidAmount",
          "ownerConfirmations",
          "founderSignatures",
          "rejectedByOwner",
          "rejectedByFounder",
          "sentToProcess",
          "sentToRegister",
          "feeInvoicePdfBytes",
          "certificatePdfBytes");

  private static VariablePolicyRegistry registry() throws IOException {
    return new VariablePolicyRegistry(new String[] {VariablePolicyRegistry.DEFAULT_LOCATION});
  }

  @Test
  void everySystemFactOccursInAService() throws IOException {
    VariablePolicyRegistry policies = registry();
    assertThat(policies.all().keySet()).containsAll(SERVICES);
    Set<String> inPolicies = new HashSet<>();
    policies
        .all()
        .values()
        .forEach(
            p -> {
              inPolicies.addAll(p.start());
              p.forms().values().forEach(inPolicies::addAll);
            });
    String specs = specText();
    Set<String> engineSet = new HashSet<>(CaseOwner.VARIABLES);
    engineSet.add(VariablePolicy.CASE_NUMBER_VARIABLE);
    engineSet.add(CaseLanguage.VARIABLE);

    for (String fact : CaseDataAllowlist.SYSTEM_FACTS) {
      assertThat(
              inPolicies.contains(fact)
                  || engineSet.contains(fact)
                  || specs.contains("`" + fact + "`"))
          .as(
              "system fact %s is written by a policy, the engine, the assisted start or a service"
                  + " spec",
              fact)
          .isTrue();
    }
  }

  @Test
  void noTokenConsentOrConfigurationVariablePassesForEitherService() throws IOException {
    CaseDataAllowlist allowlist = new CaseDataAllowlist(registry());
    Set<String> forbidden = new HashSet<>(NEVER_IN_HISTORY);
    forbidden.addAll(ReservedBeansPlugin.RESERVED_NAMES);

    for (String service : SERVICES) {
      for (String name : forbidden) {
        assertThat(allowlist.allows(service, name)).as("%s in %s", name, service).isFalse();
      }
    }
  }

  @Test
  void thePolicyTheDisplayedFieldsAndTheSystemFactsAreAllThatPasses() throws IOException {
    CaseDataAllowlist allowlist = new CaseDataAllowlist(registry());

    assertThat(allowlist.allows("vehicleRegistration", "pendingIdDocument")).isTrue();
    assertThat(allowlist.allows("vehicleRegistration", "pendingAoaDocument")).isFalse();
    assertThat(allowlist.allows("businessRegistration", "pendingAoaDocument")).isTrue();
    // The application lives in the case record, so the case history never copies it.
    assertThat(allowlist.allows("businessRegistration", "companyName")).isFalse();
    assertThat(allowlist.allows("vehicleRegistration", "objectId")).isFalse();
    // Shown on the review form, so an ended case's page still shows it.
    assertThat(allowlist.allows("vehicleRegistration", "price")).isTrue();
    assertThat(allowlist.allows("businessRegistration", "price")).isFalse();
    assertThat(allowlist.allows("unknownProcess", "objectId")).isFalse();
    assertThat(allowlist.allows("unknownProcess", "decision")).isTrue();
    assertThat(allowlist.allows("vehicleRegistration", null)).isFalse();
  }

  @Test
  void anEmptyRegistryLetsOnlyTheSystemFactsThrough() throws IOException {
    CaseDataAllowlist allowlist =
        new CaseDataAllowlist(
            new VariablePolicyRegistry(new String[] {"classpath*:no-such-folder/*.json"}),
            "classpath*:no-such-folder/*.form");

    assertThat(allowlist.allNames()).isEqualTo(CaseDataAllowlist.SYSTEM_FACTS);
  }

  private static String specText() throws IOException {
    StringBuilder text = new StringBuilder();
    try (Stream<Path> files = Files.walk(RepoPaths.SPECS)) {
      for (Path file :
          files
              .filter(f -> f.toString().endsWith(".md"))
              .filter(f -> !f.toString().contains("build"))
              .toList()) {
        text.append(Files.readString(file));
      }
    }
    return text.toString();
  }
}
