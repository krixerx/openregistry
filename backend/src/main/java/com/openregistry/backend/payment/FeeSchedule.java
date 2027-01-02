package com.openregistry.backend.payment;

import com.openregistry.backend.engine.EngineClient;
import com.openregistry.backend.engine.EngineClient.ProcessInstanceRef;
import com.openregistry.backend.payment.FeeCatalog.Fee;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * What a case owes. The invoice, the checkout and the callback all use this amount, never one from
 * the browser (docs/security.md rule 4).
 */
@Component
public class FeeSchedule {

  private final EngineClient engineClient;
  private final FeeCatalog feeCatalog;

  public FeeSchedule(EngineClient engineClient, FeeCatalog feeCatalog) {
    this.engineClient = engineClient;
    this.feeCatalog = feeCatalog;
  }

  public record Charge(
      String processDefinitionKey,
      String serviceName,
      String recipient,
      BigDecimal amount,
      String currency,
      String version) {}

  public boolean isPayable(String processDefinitionKey) {
    return feeCatalog.forProcess(processDefinitionKey).isPresent();
  }

  /** Before the case waits for its fee, the amount is not settled. */
  public boolean isDue(ProcessInstanceRef instance) {
    return isPayable(instance.definitionKey())
        && engineClient.waitsForMessage(instance.id(), PaymentCallbackController.PAYMENT_MESSAGE);
  }

  /** Empty when the process has no fee. */
  public Optional<Charge> chargeFor(ProcessInstanceRef instance) {
    return feeCatalog
        .forProcess(instance.definitionKey())
        .map(fee -> charge(fee, amountFor(fee, instance.id())));
  }

  private BigDecimal amountFor(Fee fee, String pi) {
    String variable = fee.amount().variable();
    double value = variable == null ? 0 : parseAmount(engineClient.getRawVariable(pi, variable));
    return fee.amount().forValue(value);
  }

  private static Charge charge(Fee fee, BigDecimal amount) {
    return new Charge(
        fee.process(),
        fee.service(),
        fee.recipient(),
        amount.setScale(2, RoundingMode.HALF_UP),
        fee.currency(),
        fee.version());
  }

  /** The engine can hand a number over as formatted text, like "38,000". */
  static double parseAmount(Object raw) {
    if (raw instanceof Number n) return n.doubleValue();
    if (raw instanceof String s) {
      String stripped = s.replace(",", "").replace(" ", "").replace("$", "").replace("€", "");
      try {
        return Double.parseDouble(stripped);
      } catch (NumberFormatException e) {
        return 0.0;
      }
    }
    return 0.0;
  }
}
