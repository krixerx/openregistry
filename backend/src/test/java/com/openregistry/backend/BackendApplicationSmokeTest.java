package com.openregistry.backend;

import static org.assertj.core.api.Assertions.assertThat;

import com.openregistry.backend.engine.EngineClient;
import com.openregistry.backend.security.CaseAccessService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

/**
 * Starts the whole application. Only the storage client would use the network at startup, so it is
 * mocked.
 */
@Tag("pack")
@SpringBootTest
class BackendApplicationSmokeTest {

  @Test
  void contextLoads(ApplicationContext context) {
    assertThat(context.getBean(EngineClient.class)).isNotNull();
    assertThat(context.getBean(CaseAccessService.class)).isNotNull();
  }
}
