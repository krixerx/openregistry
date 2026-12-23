package com.openregistry.backend.services;

import static org.assertj.core.api.Assertions.assertThat;

import com.openregistry.backend.RepoPaths;
import com.openregistry.backend.payment.FeeCatalog;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * A service with a state fee waits for it in {@code Task_WaitForPayment}, the name the payment
 * notification and the portal go by, and no other service uses that name.
 */
class PaymentStepTest {

  private static final String STEP = "Task_WaitForPayment";
  private static final Pattern PROCESS_ID =
      Pattern.compile("<(?:\\w+:)?process\\s[^>]*?\\bid=\"([^\"]+)\"");

  @Tag("pack")
  @Test
  void everyServiceWithAFeeNamesItsPaymentStep() throws IOException {
    FeeCatalog fees = new FeeCatalog(new String[] {"classpath*:payment/*.yaml"});
    int withFee = 0;
    try (Stream<Path> files = Files.walk(RepoPaths.PROCESSES)) {
      for (Path file : files.filter(f -> f.toString().endsWith(".bpmn")).toList()) {
        String bpmn = Files.readString(file);
        Matcher id = PROCESS_ID.matcher(bpmn);
        assertThat(id.find()).as(file + " has a process id").isTrue();
        boolean fee = fees.forProcess(id.group(1)).isPresent();
        withFee += fee ? 1 : 0;
        assertThat(problem(bpmn, fee)).as(file.toString()).isEmpty();
      }
    }
    try (Stream<Path> descriptors = Files.list(RepoPaths.RESOURCES.resolve("payment"))) {
      assertThat(withFee).as("services with a fee").isEqualTo((int) descriptors.count());
    }
  }

  @Test
  void aFeeServiceWithAnotherStepNameIsRefused() {
    assertThat(problem(bpmn("receiveTask", STEP), true)).isEmpty();
    assertThat(problem(bpmn("receiveTask", "Task_AwaitFee"), true)).isPresent();
    assertThat(problem(bpmn("userTask", STEP), true)).isPresent();
  }

  @Test
  void theNameIsReservedForAFee() {
    assertThat(problem(bpmn("receiveTask", "Task_AwaitFee"), false)).isEmpty();
    assertThat(problem(bpmn("receiveTask", STEP), false)).isPresent();
  }

  private static Optional<String> problem(String bpmn, boolean fee) {
    List<ServiceModel.Step> named =
        ServiceModel.parse("p", bpmn).steps().stream().filter(s -> s.id().equals(STEP)).toList();
    if (!fee) {
      return named.isEmpty() ? Optional.empty() : Optional.of("no state fee, yet it has " + STEP);
    }
    return named.size() == 1 && named.getFirst().type().equals("receiveTask")
        ? Optional.empty()
        : Optional.of("a service with a state fee needs the receive task " + STEP);
  }

  private static String bpmn(String type, String id) {
    return """
        <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL">
          <bpmn:process id="p"><bpmn:%s id="%s" /></bpmn:process>
        </bpmn:definitions>
        """
        .formatted(type, id);
  }
}
