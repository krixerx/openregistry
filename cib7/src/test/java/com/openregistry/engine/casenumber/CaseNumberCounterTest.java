package com.openregistry.engine.casenumber;

import static org.assertj.core.api.Assertions.assertThat;

import com.openregistry.engine.keycloak.KeycloakIdentityProvider;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** Parallel starts get different numbers, also when they hold every connection of the engine. */
@SpringBootTest
@ActiveProfiles("test")
class CaseNumberCounterTest {

  @Autowired CaseNumberCounter caseNumberCounter;
  @Autowired HikariDataSource hikariDataSource;
  @MockitoBean private KeycloakIdentityProvider keycloakIdentityProvider;

  @Test
  @Timeout(20)
  void aNumberIsGivenWhileStartsHoldEveryConnection() throws Exception {
    String process = "process-" + UUID.randomUUID();
    List<Connection> held = new ArrayList<>();
    try {
      for (int i = 0; i < hikariDataSource.getMaximumPoolSize(); i++) {
        held.add(hikariDataSource.getConnection());
      }

      assertThat(caseNumberCounter.next(process)).isEqualTo(1);
    } finally {
      for (Connection connection : held) {
        connection.close();
      }
    }
  }

  @Test
  void parallelStartsGetDifferentNumbers() throws Exception {
    String process = "process-" + UUID.randomUUID();
    caseNumberCounter.next(process);
    List<Future<Long>> numbers = new ArrayList<>();
    try (ExecutorService starts = Executors.newFixedThreadPool(10)) {
      for (int i = 0; i < 30; i++) {
        numbers.add(starts.submit(() -> caseNumberCounter.next(process)));
      }
    }

    List<Long> given = new ArrayList<>();
    for (Future<Long> number : numbers) {
      given.add(number.get());
    }
    assertThat(given).doesNotHaveDuplicates().hasSize(30);
  }
}
