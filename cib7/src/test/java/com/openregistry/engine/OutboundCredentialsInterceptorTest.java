package com.openregistry.engine;

import static com.openregistry.engine.OutboundCredentialsInterceptor.API_KEY_HEADER;
import static com.openregistry.engine.OutboundCredentialsInterceptor.AUTHORIZATION_HEADER;
import static com.openregistry.engine.OutboundCredentialsInterceptor.INTERNAL_TOKEN_HEADER;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.apache.hc.core5.http.message.BasicClassicHttpRequest;
import org.cibseven.connect.spi.ConnectorInvocation;
import org.cibseven.connect.spi.ConnectorRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Each credential goes only to its own destination, whatever the BPMN sets (docs/security.md rule
 * 9).
 */
class OutboundCredentialsInterceptorTest {

  private static final String KEY = "patchbay-key";
  private static final String TOKEN = "internal-token";
  private static final String REGISTRY_TOKEN = "registry-token";
  private static final String DOCUMENTS_TOKEN = "documents-token";
  private static final String BEARER = "Bearer " + REGISTRY_TOKEN;

  private final OutboundCredentialsInterceptor outboundCredentialsInterceptor =
      new OutboundCredentialsInterceptor(
          "http://patchbay:8080",
          "http://backend:8085",
          "http://domain-registry:3000",
          "http://document-service:8086",
          KEY,
          TOKEN,
          REGISTRY_TOKEN,
          DOCUMENTS_TOKEN);

  @Test
  void keyOnlyOnPatchbayIntegrations() throws Exception {
    BasicClassicHttpRequest request =
        send("POST", "http://patchbay:8080/api/v1/integrations/mail-send");
    assertEquals(KEY, request.getFirstHeader(API_KEY_HEADER).getValue());
    assertNull(request.getFirstHeader(INTERNAL_TOKEN_HEADER));
    assertNull(request.getFirstHeader(AUTHORIZATION_HEADER));
  }

  @Test
  void tokenOnlyOnBackendInternal() throws Exception {
    BasicClassicHttpRequest request =
        send("POST", "http://backend:8085/api/internal/payments/quote/pi-1");
    assertEquals(TOKEN, request.getFirstHeader(INTERNAL_TOKEN_HEADER).getValue());
    assertNull(request.getFirstHeader(API_KEY_HEADER));
    assertNull(request.getFirstHeader(AUTHORIZATION_HEADER));
  }

  @Test
  void bearerOnlyOnTheRegistryRpc() throws Exception {
    BasicClassicHttpRequest request =
        send("POST", "http://domain-registry:3000/rpc/lookup_vehicles");
    assertEquals(BEARER, request.getFirstHeader(AUTHORIZATION_HEADER).getValue());
    assertNull(request.getFirstHeader(API_KEY_HEADER));
    assertNull(request.getFirstHeader(INTERNAL_TOKEN_HEADER));
  }

  @ParameterizedTest
  @ValueSource(strings = {"/v1/documents", "/v1/uploads/file"})
  void theDocumentsSecretOnlyOnTheDocumentService(String path) throws Exception {
    BasicClassicHttpRequest request =
        new BasicClassicHttpRequest("POST", "http://document-service:8086" + path);
    request.addHeader(AUTHORIZATION_HEADER, "Bearer forged");
    outboundCredentialsInterceptor.handleInvocation(invocation(request));
    assertEquals(1, request.getHeaders(AUTHORIZATION_HEADER).length);
    assertEquals(
        "Bearer " + DOCUMENTS_TOKEN, request.getFirstHeader(AUTHORIZATION_HEADER).getValue());
    assertNull(request.getFirstHeader(API_KEY_HEADER));
    assertNull(request.getFirstHeader(INTERNAL_TOKEN_HEADER));
  }

  @Test
  void keyOnAnIntegrationWithAQuery() throws Exception {
    BasicClassicHttpRequest request =
        send("GET", "http://patchbay:8080/api/v1/integrations/person-read?key=95121206634");
    assertEquals(KEY, request.getFirstHeader(API_KEY_HEADER).getValue());
    assertNull(request.getFirstHeader(INTERNAL_TOKEN_HEADER));
  }

  @Test
  void aQueryNamingTheIntegrationPathDoesNotBringTheKeyToTheBackend() throws Exception {
    BasicClassicHttpRequest request =
        send(
            "GET",
            "http://backend:8085/api/internal/documents/x?next=/api/v1/integrations/mail-send");
    assertEquals(TOKEN, request.getFirstHeader(INTERNAL_TOKEN_HEADER).getValue());
    assertNull(request.getFirstHeader(API_KEY_HEADER));
  }

  @Test
  void hostAndSchemeCompareCaseInsensitivelyAndDefaultPortCounts() throws Exception {
    OutboundCredentialsInterceptor outboundCredentialsInterceptor =
        new OutboundCredentialsInterceptor(
            "http://patchbay",
            "http://backend:8085",
            "http://domain-registry:3000",
            "http://document-service:8086",
            KEY,
            TOKEN,
            "r",
            "d");
    BasicClassicHttpRequest request =
        new BasicClassicHttpRequest("POST", "HTTP://PatchBay:80/api/v1/integrations/mail-send");
    outboundCredentialsInterceptor.handleInvocation(invocation(request));
    assertEquals(KEY, request.getFirstHeader(API_KEY_HEADER).getValue());
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "http://backend:8085/api/public/consent/owner/X",
        "http://backend:8085/api/internalx/y",
        "http://backend:8085/api/documents/x",
        "http://backend:8085/api/internal/../public/consent/x",
        "http://backend:8085/api/internal/./../../api/public/x",
        "http://patchbay:8080/admin/integrations",
        "http://patchbay:8080/api/v1/integrations/../../../admin/api/x",
        "http://patchbay:8080/api/internal/payments/quote/pi-1",
        "http://backend:8085/api/v1/integrations/mail-send",
        "http://evil.example/api/internal/x",
        "http://evil.example/api/v1/integrations/mail-send",
        "http://backend:9999/api/internal/x",
        "https://backend:8085/api/internal/x",
        "http://patchbay:8081/api/v1/integrations/mail-send",
        // Host suffixes and user info.
        "http://backend:8085.evil/api/internal/x",
        "http://backend.evil:8085/api/internal/x",
        "http://backend:8085@evil/api/internal/x",
        "http://patchbay:8080@evil/api/v1/integrations/mail-send",
        "http://domain-registry:3000/",
        "http://domain-registry:3000/vehicles",
        "http://domain-registry:3000/rpc/../vehicles",
        "http://domain-registry:3000/api/internal/x",
        "http://domain-registry:3000/api/v1/integrations/mail-send",
        "http://backend:8085/rpc/lookup_vehicles",
        "http://patchbay:8080/rpc/lookup_vehicles",
        "http://evil.example/rpc/lookup_vehicles",
        "http://domain-registry:3001/rpc/lookup_vehicles",
        "https://domain-registry:3000/rpc/lookup_vehicles",
        "http://domain-registry:3000.evil/rpc/lookup_vehicles",
        "http://domain-registry:3000@evil/rpc/lookup_vehicles",
        "http://document-service:8086/actuator/health",
        "http://document-service:8086/v1",
        "http://document-service:8086/v1/../actuator/health",
        "http://document-service:8086/rpc/lookup_vehicles",
        "http://document-service:9999/v1/documents",
        "http://document-service:8086.evil/v1/documents",
        "http://document-service:8086@evil/v1/documents",
        "http://backend:8085/v1/documents",
        "http://domain-registry:3000/v1/documents",
        "http://patchbay:8080/v1/documents",
        "http://evil.example/v1/documents"
      })
  void noCredentialElsewhere(String uri) throws Exception {
    BasicClassicHttpRequest request = send("POST", uri);
    assertNull(request.getFirstHeader(API_KEY_HEADER), uri);
    assertNull(request.getFirstHeader(INTERNAL_TOKEN_HEADER), uri);
    assertNull(request.getFirstHeader(AUTHORIZATION_HEADER), uri);
  }

  @Test
  void bpmnSetHeadersAreReplacedOnTheirDestination() throws Exception {
    BasicClassicHttpRequest request =
        new BasicClassicHttpRequest("POST", "http://backend:8085/api/internal/x");
    request.addHeader(INTERNAL_TOKEN_HEADER, "forged");
    request.addHeader("x-internal-token", "forged-too");
    request.addHeader(API_KEY_HEADER, "forged");
    request.addHeader(AUTHORIZATION_HEADER, "Bearer forged");
    outboundCredentialsInterceptor.handleInvocation(invocation(request));
    assertEquals(1, request.getHeaders(INTERNAL_TOKEN_HEADER).length);
    assertEquals(TOKEN, request.getFirstHeader(INTERNAL_TOKEN_HEADER).getValue());
    assertNull(request.getFirstHeader(API_KEY_HEADER));
    assertNull(request.getFirstHeader(AUTHORIZATION_HEADER));
  }

  @Test
  void aBpmnSetAuthorizationIsReplacedOnTheRegistry() throws Exception {
    BasicClassicHttpRequest request =
        new BasicClassicHttpRequest("POST", "http://domain-registry:3000/rpc/upsert_books");
    request.addHeader("authorization", "Bearer forged");
    request.addHeader(INTERNAL_TOKEN_HEADER, "forged");
    outboundCredentialsInterceptor.handleInvocation(invocation(request));
    assertEquals(1, request.getHeaders(AUTHORIZATION_HEADER).length);
    assertEquals(BEARER, request.getFirstHeader(AUTHORIZATION_HEADER).getValue());
    assertNull(request.getFirstHeader(INTERNAL_TOKEN_HEADER));
  }

  @Test
  void bpmnSetHeadersAreRemovedEverywhereElse() throws Exception {
    for (String uri :
        new String[] {
          "http://patchbay:8080/api/v1/integrations/pack-x",
          "http://backend:8085/api/public/x",
          "http://evil.example/"
        }) {
      BasicClassicHttpRequest request = new BasicClassicHttpRequest("POST", uri);
      request.addHeader(INTERNAL_TOKEN_HEADER, "forged");
      request.addHeader("X-Api-Key", "forged");
      request.addHeader(AUTHORIZATION_HEADER, "Bearer forged");
      outboundCredentialsInterceptor.handleInvocation(invocation(request));
      assertNull(request.getFirstHeader(INTERNAL_TOKEN_HEADER), uri);
      assertNull(request.getFirstHeader(AUTHORIZATION_HEADER), uri);
      if (uri.startsWith("http://patchbay")) {
        assertEquals(1, request.getHeaders(API_KEY_HEADER).length, uri);
        assertEquals(KEY, request.getFirstHeader(API_KEY_HEADER).getValue(), uri);
      } else {
        assertNull(request.getFirstHeader(API_KEY_HEADER), uri);
      }
    }
  }

  private BasicClassicHttpRequest send(String method, String uri) throws Exception {
    BasicClassicHttpRequest request = new BasicClassicHttpRequest(method, uri);
    outboundCredentialsInterceptor.handleInvocation(invocation(request));
    return request;
  }

  private static ConnectorInvocation invocation(BasicClassicHttpRequest target) {
    return new ConnectorInvocation() {
      @Override
      public Object getTarget() {
        return target;
      }

      @Override
      public ConnectorRequest<?> getRequest() {
        return null;
      }

      @Override
      public Object proceed() {
        return null;
      }
    };
  }
}
