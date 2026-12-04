package com.openregistry.backend.registry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.openregistry.backend.engine.EngineClient;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * Registry writes (platform API 3.2) through the real filter chains, on the test-only {@code
 * test-books} entity: strict typed upserts, the atomic increment, and the refusals of
 * docs/security.md rule 5 (internal token, no public write path).
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(
    properties = {
      "app.internal-task-token=" + RegistryWritesTest.TOKEN,
      "app.registry.locations=classpath*:registry/*.yaml,classpath*:registry-test/*.yaml",
      "app.registry.migrations=classpath:db/registry,classpath:db/registry-test"
    })
class RegistryWritesTest {

  static final String TOKEN = "test-internal-token";
  private static final String BOOKS = "/api/internal/registry/test-books/";

  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate jdbc;
  @MockitoBean S3Client s3Client;
  @MockitoBean S3Presigner s3Presigner;
  @MockitoBean EngineClient engine;

  private ResultActions upsert(String key, String body) throws Exception {
    return mvc.perform(
        put(BOOKS + key)
            .header("X-Internal-Token", TOKEN)
            .contentType(MediaType.APPLICATION_JSON)
            .content(body));
  }

  private ResultActions increment(String key, String body) throws Exception {
    return mvc.perform(
        post(BOOKS + key + "/increment")
            .header("X-Internal-Token", TOKEN)
            .contentType(MediaType.APPLICATION_JSON)
            .content(body));
  }

  private int rows(String code) {
    return jdbc.queryForObject(
        "select count(*) from \"registry\".\"reg_test_books\" where \"code\" = ?",
        Integer.class,
        code);
  }

  @Test
  void upsertInsertsThenUpdatesOnlyTheFieldsSent() throws Exception {
    upsert("NEW-1", "{\"title\":\"First\",\"lastNumber\":5,\"weight\":1.5,\"active\":true}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.code").value("NEW-1"))
        .andExpect(jsonPath("$.lastNumber").value(5));
    upsert("NEW-1", "{\"code\":\"NEW-1\",\"title\":\"Second\"}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.title").value("Second"))
        .andExpect(jsonPath("$.lastNumber").value(5))
        .andExpect(jsonPath("$.active").value(true));
    mvc.perform(get(BOOKS + "NEW-1").header("X-Internal-Token", TOKEN))
        .andExpect(jsonPath("$.title").value("Second"));
    assertEquals(1, rows("NEW-1"));
  }

  @Test
  void bodyOutsideTheDescriptorIs400AndWritesNothing() throws Exception {
    upsert("BAD-1", "{\"title\":\"T\",\"lastNumber\":1,\"owner\":\"x\"}")
        .andExpect(status().isBadRequest());
    upsert("BAD-1", "{\"title\":\"T\",\"lastNumber\":\"1\"}").andExpect(status().isBadRequest());
    upsert("BAD-1", "{\"title\":\"T\",\"lastNumber\":1.5}").andExpect(status().isBadRequest());
    upsert("BAD-1", "{\"title\":7,\"lastNumber\":1}").andExpect(status().isBadRequest());
    upsert("BAD-1", "{\"title\":\"T\",\"lastNumber\":1,\"active\":\"yes\"}")
        .andExpect(status().isBadRequest());
    upsert("BAD-1", "{\"title\":\"T\",\"lastNumber\":1,\"weight\":\"heavy\"}")
        .andExpect(status().isBadRequest());
    upsert("BAD-1", "{\"title\":\"" + "x".repeat(21) + "\",\"lastNumber\":1}")
        .andExpect(status().isBadRequest());
    upsert("BAD-1", "[1,2]").andExpect(status().isBadRequest());
    // The key comes from the path: a different one in the body, or one too long, is refused.
    upsert("BAD-1", "{\"code\":\"OTHER\",\"title\":\"T\",\"lastNumber\":1}")
        .andExpect(status().isBadRequest());
    upsert("K".repeat(11), "{\"title\":\"T\",\"lastNumber\":1}").andExpect(status().isBadRequest());
    // A required column left out on insert.
    upsert("BAD-1", "{\"title\":\"T\"}").andExpect(status().isBadRequest());
    assertEquals(0, rows("BAD-1"));
    // An identifier-shaped field name is just an unknown field.
    upsert("BAD-1", "{\"title\\\" = 'x' --\":\"T\"}").andExpect(status().isBadRequest());
  }

  @Test
  void writesNeedTheInternalTokenAndHaveNoPublicPath() throws Exception {
    mvc.perform(
            put(BOOKS + "NOTOKEN")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\":\"T\",\"lastNumber\":1}"))
        .andExpect(status().isUnauthorized());
    mvc.perform(
            post(BOOKS + "BOOK-A/increment")
                .header("X-Internal-Token", "wrong")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"by\":1}"))
        .andExpect(status().isUnauthorized());
    for (var request :
        List.of(
            put("/api/public/registry/test-books/PUBLIC"),
            post("/api/public/registry/test-books/BOOK-A/increment"),
            put("/api/public/registry/vehicles/PUBLIC"))) {
      int code =
          mvc.perform(
                  request
                      .contentType(MediaType.APPLICATION_JSON)
                      .content("{\"title\":\"T\",\"by\":1}"))
              .andReturn()
              .getResponse()
              .getStatus();
      assertTrue(code >= 400 && code < 500, "public write answered " + code);
    }
    assertEquals(0, rows("NOTOKEN") + rows("PUBLIC"));
    assertEquals(
        0,
        jdbc.queryForObject(
            "select \"last_number\" from \"registry\".\"reg_test_books\" where \"code\" = 'BOOK-A'",
            Integer.class));
  }

  @Test
  void anEntityWithoutTheOperationIs404() throws Exception {
    // plates offers lookup only.
    mvc.perform(
            put("/api/internal/registry/plates/123ABC")
                .header("X-Internal-Token", TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"holder\":\"X\"}"))
        .andExpect(status().isNotFound());
    mvc.perform(
            post("/api/internal/registry/plates/123ABC/increment")
                .header("X-Internal-Token", TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"by\":1}"))
        .andExpect(status().isNotFound());
  }

  @Test
  void incrementChecksItsBodyAndTheRow() throws Exception {
    increment("NOBOOK", "{\"by\":1}").andExpect(status().isNotFound());
    for (String body :
        List.of(
            "{}",
            "{\"by\":0}",
            "{\"by\":-1}",
            "{\"by\":1001}",
            "{\"by\":\"1\"}",
            "{\"by\":1,\"x\":1}")) {
      increment("BOOK-A", body).andExpect(status().isBadRequest());
    }
  }

  @Test
  void parallelIncrementsNeverHandOutTheSameNumber() throws Exception {
    upsert("PAR-1", "{\"title\":\"Parallel\",\"lastNumber\":100}").andExpect(status().isOk());
    int calls = 16;
    ExecutorService pool = Executors.newFixedThreadPool(8);
    try {
      CountDownLatch go = new CountDownLatch(1);
      List<Future<Integer>> results = new ArrayList<>();
      for (int i = 0; i < calls; i++) {
        results.add(
            pool.submit(
                () -> {
                  go.await();
                  String body =
                      increment("PAR-1", "{\"by\":2}")
                          .andExpect(status().isOk())
                          .andReturn()
                          .getResponse()
                          .getContentAsString();
                  return Integer.valueOf(body.replaceAll(".*\"lastNumber\":(\\d+).*", "$1"));
                }));
      }
      go.countDown();
      Set<Integer> seen = new HashSet<>();
      for (Future<Integer> result : results) {
        seen.add(result.get(60, TimeUnit.SECONDS));
      }
      assertEquals(calls, seen.size(), "distinct values: " + seen);
      mvc.perform(get(BOOKS + "PAR-1").header("X-Internal-Token", TOKEN))
          .andExpect(jsonPath("$.lastNumber").value(100 + 2 * calls));
    } finally {
      pool.shutdownNow();
    }
  }
}
