package com.openregistry.backend.payment;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** The payment sessions. */
public interface PaymentSessionRepository extends JpaRepository<PaymentSession, String> {

  Optional<PaymentSession> findFirstByProcessInstanceIdAndStatusOrderByCreatedAtDesc(
      String processInstanceId, String status);
}
