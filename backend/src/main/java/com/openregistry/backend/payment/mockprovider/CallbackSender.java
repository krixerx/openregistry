package com.openregistry.backend.payment.mockprovider;

/** Delivers a signed callback; tests put in one that does not use the network. */
public interface CallbackSender {

  /** True when the receiver answered 2xx. */
  boolean send(byte[] body, String signature);
}
