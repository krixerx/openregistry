package com.openregistry.backend.docs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.openregistry.backend.engine.EngineClient;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The published OpenAPI description and Swagger UI: public, and only the citizen portal's paths.
 */
@SpringBootTest(
    properties = {
      "springdoc.swagger-ui.oauth.client-id=openregistry-api-docs",
      "spring.security.oauth2.resourceserver.jwt.issuer-uri=https://id.example.test/realms/openregistry"
    })
@AutoConfigureMockMvc
class OpenApiDocsTest {

  private static final String SPEC = "/api/public/docs/openapi.json";
  private static final String UI = "/api/public/docs/swagger-ui/";

  private static final Set<String> OPERATIONS =
      Set.of(
          "GET /api/public/services",
          "GET /api/services/{key}/model",
          "POST /api/forms/processes/{processKey}/start",
          "GET /api/forms/tasks/{taskId}",
          "POST /api/forms/tasks/{taskId}",
          "PUT /api/forms/tasks/{taskId}/draft",
          "GET /api/forms/cases/{caseId}",
          "GET /api/tasks",
          "GET /api/tasks/{taskId}",
          "GET /api/tasks/{taskId}/form",
          "GET /api/cases",
          "GET /api/cases/count",
          "GET /api/cases/drafts",
          "DELETE /api/cases/{processInstanceId}",
          "GET /api/cases/{processInstanceId}/history",
          "GET /api/cases/{processInstanceId}/last-form",
          "GET /api/cases/{processInstanceId}/payment-link",
          "GET /api/notifications",
          "POST /api/notifications/read",
          "POST /api/documents/upload-url",
          "POST /api/documents/stage",
          "POST /api/documents/{processInstanceId}/attachments",
          "GET /api/documents/{processInstanceId}",
          "GET /api/documents/mine",
          "GET /api/documents/attachments/{attachmentId}/download-url",
          "GET /api/public/certificates/{token}",
          "GET /api/public/payments/{token}",
          "POST /api/public/payments/{token}/checkout",
          "GET /api/public/consent/{purpose}/{token}/status",
          "POST /api/public/consent/{purpose}/{token}",
          "POST /api/public/consent/{purpose}/{token}/send",
          "GET /api/public/consent/{purpose}/{token}/documents/{name}/download-url");

  private static final List<String> NEVER_DESCRIBED =
      List.of(
          "/api/internal",
          "/api/backoffice",
          "/api/admin",
          "/api/review",
          "/api/statistics",
          "/api/public/mock-provider",
          "/api/public/payments/callback",
          "/api/cases/search",
          "/api/notifications/stream");

  private static final Set<String> METHODS = Set.of("get", "put", "post", "delete", "patch");

  @Autowired MockMvc mvc;
  @MockitoBean EngineClient engineClient;
  @MockitoBean S3Client s3Client;
  @MockitoBean S3Presigner s3Presigner;

  private JsonNode spec;

  @BeforeEach
  void readSpec() throws Exception {
    MockHttpServletResponse response = mvc.perform(get(SPEC)).andReturn().getResponse();
    assertThat(response.getStatus()).isEqualTo(HttpStatus.OK.value());
    spec = new ObjectMapper().readTree(response.getContentAsString());
  }

  @Test
  void theSpecIsServedWithoutSignIn() {
    assertThat(spec.path("info").path("title").asString()).isEqualTo("OpenRegistry citizen API");
    assertThat(spec.path("servers").get(0).path("url").asString()).isEqualTo("/");
  }

  @Test
  void theSpecDescribesExactlyTheCitizenOperations() {
    Set<String> operations = new TreeSet<>();
    operations((path, method, operation) -> operations.add(method.toUpperCase() + " " + path));
    assertThat(operations).containsExactlyInAnyOrderElementsOf(OPERATIONS);
    for (String path : spec.path("paths").propertyNames()) {
      assertThat(NEVER_DESCRIBED).noneMatch(path::startsWith);
    }
  }

  @Test
  void everyOperationHasASummaryAndATag() {
    operations(
        (path, method, operation) -> {
          assertThat(operation.path("summary").asString("")).as(method + " " + path).isNotBlank();
          assertThat(operation.path("tags").size()).as(method + " " + path).isEqualTo(1);
        });
  }

  @Test
  void signInIsRequiredExactlyOutsideThePublicPaths() {
    assertThat(spec.has("security")).isFalse();
    JsonNode scheme = spec.path("components").path("securitySchemes").path("keycloak");
    assertThat(scheme.path("type").asString()).isEqualTo("oauth2");
    JsonNode flow = scheme.path("flows").path("authorizationCode");
    assertThat(flow.path("authorizationUrl").asString())
        .isEqualTo("https://id.example.test/realms/openregistry/protocol/openid-connect/auth");
    assertThat(flow.path("tokenUrl").asString())
        .isEqualTo("https://id.example.test/realms/openregistry/protocol/openid-connect/token");
    operations(
        (path, method, operation) -> {
          JsonNode security = operation.path("security");
          if (path.startsWith("/api/public/")) {
            assertThat(security.isMissingNode() || security.isEmpty())
                .as(method + " " + path)
                .isTrue();
            assertThat(operation.path("responses").has("401")).as(method + " " + path).isFalse();
          } else {
            assertThat(security.size()).as(method + " " + path).isEqualTo(1);
            assertThat(security.get(0).has("keycloak")).as(method + " " + path).isTrue();
            assertThat(operation.path("responses").has("401")).as(method + " " + path).isTrue();
          }
        });
  }

  @Test
  void everySuccessBodyAndRefusalHasARealSchema() {
    operations(
        (path, method, operation) -> {
          for (Map.Entry<String, JsonNode> response : operation.path("responses").properties()) {
            String what = method + " " + path + " " + response.getKey();
            JsonNode content = response.getValue().path("content");
            if ("204".equals(response.getKey())) {
              assertThat(content.isMissingNode()).as(what).isTrue();
            } else if (response.getKey().startsWith("2")) {
              assertThat(content.propertyNames()).as(what).containsExactly("application/json");
              assertThat(isDescribed(content.path("application/json").path("schema")))
                  .as(what)
                  .isTrue();
            } else {
              assertThat(content.path("application/json").path("schema").path("$ref").asString())
                  .as(what)
                  .isEqualTo("#/components/schemas/ApiError");
            }
          }
        });
    for (Map.Entry<String, JsonNode> schema :
        spec.path("components").path("schemas").properties()) {
      assertThat(schema.getValue().isEmpty()).as(schema.getKey()).isFalse();
    }
    JsonNode error = spec.path("components").path("schemas").path("ApiError");
    assertThat(error.path("type").asString()).isEqualTo("object");
    assertThat(error.path("properties").propertyNames())
        .containsExactlyInAnyOrder("code", "message");
  }

  @Test
  void everySchemaReferenceResolves() {
    List<String> refs = new ArrayList<>();
    collectRefs(spec, refs);
    assertThat(refs).isNotEmpty();
    JsonNode schemas = spec.path("components").path("schemas");
    for (String ref : refs) {
      assertThat(ref).startsWith("#/components/schemas/");
      assertThat(schemas.has(ref.substring("#/components/schemas/".length()))).as(ref).isTrue();
    }
  }

  @Test
  void everyOperationAnswersSomething() {
    operations(
        (path, method, operation) ->
            assertThat(operation.path("responses").propertyNames())
                .as(method + " " + path)
                .anyMatch(code -> code.startsWith("2")));
  }

  @Test
  void theSwaggerUiAndEveryFileItLoadsAreServedWithoutSignIn() throws Exception {
    String url = "/api/public/docs/index.html";
    MockHttpServletResponse response = mvc.perform(get(url)).andReturn().getResponse();
    for (int hops = 0; response.getRedirectedUrl() != null && hops < 3; hops++) {
      url = response.getRedirectedUrl();
      response = mvc.perform(get(url)).andReturn().getResponse();
    }
    assertThat(url).isEqualTo(UI + "index.html");
    assertThat(response.getStatus()).isEqualTo(HttpStatus.OK.value());
    assertThat(response.getContentAsString()).contains("swagger-initializer.js");

    for (String file :
        List.of(
            "swagger-ui.css",
            "index.css",
            "favicon-32x32.png",
            "favicon-16x16.png",
            "swagger-ui-bundle.js",
            "swagger-ui-standalone-preset.js",
            "oauth2-redirect.html",
            "oauth2-redirect.js")) {
      assertThat(mvc.perform(get(UI + file)).andReturn().getResponse().getStatus())
          .as(file)
          .isEqualTo(HttpStatus.OK.value());
    }

    MockHttpServletResponse initializer =
        mvc.perform(get(UI + "swagger-initializer.js")).andReturn().getResponse();
    assertThat(initializer.getStatus()).isEqualTo(HttpStatus.OK.value());
    assertThat(initializer.getContentAsString())
        .contains("\"configUrl\" : \"" + SPEC + "/swagger-config\"")
        .contains("\"clientId\":\"openregistry-api-docs\"")
        .contains("\"usePkceWithAuthorizationCodeGrant\":true");

    MockHttpServletResponse config =
        mvc.perform(get(SPEC + "/swagger-config")).andReturn().getResponse();
    assertThat(config.getStatus()).isEqualTo(HttpStatus.OK.value());
    assertThat(config.getContentAsString())
        .contains("\"url\":\"" + SPEC + "\"")
        .contains(UI + "oauth2-redirect.html");
  }

  /** A schema that names a component or a type other than a bare object. */
  private boolean isDescribed(JsonNode schema) {
    String ref = schema.path("$ref").asString("");
    if (!ref.isEmpty()) {
      JsonNode target =
          spec.path("components").path("schemas").path(ref.substring(ref.lastIndexOf('/') + 1));
      return !target.isMissingNode() && isDescribed(target);
    }
    if (schema.has("items")) {
      return isDescribed(schema.path("items"));
    }
    List<String> keys = new ArrayList<>(schema.propertyNames());
    keys.removeAll(List.of("type", "types", "description"));
    return !keys.isEmpty()
        || (schema.has("type") && !"object".equals(schema.path("type").asString()));
  }

  private static void collectRefs(JsonNode node, List<String> refs) {
    if (node.isObject() && node.path("$ref").isString()) {
      refs.add(node.path("$ref").asString());
    }
    for (JsonNode child : node) {
      collectRefs(child, refs);
    }
  }

  private void operations(OperationCheck check) {
    for (Map.Entry<String, JsonNode> path : spec.path("paths").properties()) {
      for (Map.Entry<String, JsonNode> method : path.getValue().properties()) {
        if (METHODS.contains(method.getKey())) {
          check.accept(path.getKey(), method.getKey(), method.getValue());
        }
      }
    }
  }

  private interface OperationCheck {
    void accept(String path, String method, JsonNode operation);
  }
}
