package com.openregistry.backend.payment;

import java.math.BigDecimal;

/**
 * The payment provider as the backend sees it. The outcome comes only through {@link
 * PaymentCallbackController}.
 */
public interface PaymentProvider {

  /** The address to send the payer to; the provider sends them back to {@code returnPath}. */
  String startCheckout(
      String sessionId,
      String reference,
      BigDecimal amount,
      String currency,
      String merchantName,
      String returnPath);
}
