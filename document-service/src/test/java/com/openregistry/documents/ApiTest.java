package com.openregistry.documents;

import com.openregistry.documents.records.DocumentRepository;
import com.openregistry.documents.storage.BucketBootstrap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.client.RestTestClient;

/** Runs the whole service on a real port, with files in memory. */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "app.callers.engine-token=" + ApiTest.ENGINE,
      "app.callers.backend-token=" + ApiTest.BACKEND,
      "app.s3.max-bytes=1000",
    })
@AutoConfigureRestTestClient
@Import(ApiTest.Storage.class)
public abstract class ApiTest {

  public static final String ENGINE = "engine-test-token";
  public static final String BACKEND = "backend-test-token";

  protected final RestTestClient restTestClient;
  protected final DocumentRepository documentRepository;
  protected final MemoryFileStore memoryFileStore;

  @MockitoBean private BucketBootstrap bucketBootstrap;

  protected ApiTest(
      RestTestClient restTestClient,
      DocumentRepository documentRepository,
      MemoryFileStore memoryFileStore) {
    this.restTestClient = restTestClient;
    this.documentRepository = documentRepository;
    this.memoryFileStore = memoryFileStore;
  }

  @BeforeEach
  void empty() {
    documentRepository.deleteAll();
    memoryFileStore.clear();
  }

  protected RestTestClient.ResponseSpec post(String token, String path, Object body) {
    return restTestClient
        .post()
        .uri(path)
        .headers(h -> h.setBearerAuth(token))
        .contentType(MediaType.APPLICATION_JSON)
        .body(body)
        .exchange();
  }

  protected RestTestClient.ResponseSpec get(String token, String path) {
    return restTestClient.get().uri(path).headers(h -> h.setBearerAuth(token)).exchange();
  }

  protected static Map<String, Object> owner(String type, String id) {
    return Map.of("type", type, "id", id);
  }

  @SuppressWarnings("unchecked")
  protected static String id(RestTestClient.ResponseSpec response) {
    return (String)
        ((Map<String, Object>) response.expectBody(Map.class).returnResult().getResponseBody())
            .get("id");
  }

  /** Replaces the storage. */
  @TestConfiguration(proxyBeanMethods = false)
  static class Storage {

    @Bean
    @Primary
    MemoryFileStore memoryFileStore() {
      return new MemoryFileStore();
    }
  }
}
