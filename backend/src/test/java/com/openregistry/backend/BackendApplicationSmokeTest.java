package com.openregistry.backend;

import static org.assertj.core.api.Assertions.assertThat;

import com.openregistry.backend.engine.EngineClient;
import com.openregistry.backend.security.CaseAccessService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * Starts the whole application. Only the storage client would use the network at startup, so it is
 * mocked.
 */
@Tag("pack")
@SpringBootTest
class BackendApplicationSmokeTest {

  @MockitoBean S3Client s3Client;
  @MockitoBean S3Presigner s3Presigner;

  @Test
  void contextLoads(ApplicationContext context) {
    assertThat(context.getBean(EngineClient.class)).isNotNull();
    assertThat(context.getBean(CaseAccessService.class)).isNotNull();
  }
}
