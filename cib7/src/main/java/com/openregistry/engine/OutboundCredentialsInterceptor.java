package com.openregistry.engine;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.HttpRequest;
import org.apache.hc.core5.io.CloseMode;
import org.apache.hc.core5.util.Timeout;
import org.cibseven.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.cibseven.connect.Connectors;
import org.cibseven.connect.httpclient.impl.AbstractHttpConnector;
import org.cibseven.connect.spi.Connector;
import org.cibseven.connect.spi.ConnectorInvocation;
import org.cibseven.connect.spi.ConnectorRequest;
import org.cibseven.connect.spi.ConnectorRequestInterceptor;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Sends each credential only to its own destination, whatever headers the BPMN set, and fails
 * refused and redirected calls (docs/cib7.md, docs/security.md rule 9).
 */
@Component
public class OutboundCredentialsInterceptor extends AbstractProcessEnginePlugin
    implements ConnectorRequestInterceptor {

  public static final String API_KEY_HEADER = "X-API-Key";
  public static final String INTERNAL_TOKEN_HEADER = "X-Internal-Token";
  public static final String AUTHORIZATION_HEADER = "Authorization";

  public static final List<String> CREDENTIAL_HEADERS =
      List.of(API_KEY_HEADER, INTERNAL_TOKEN_HEADER, AUTHORIZATION_HEADER);

  /** Connector input that lets a 404 reach the process as an answer. */
  public static final String ACCEPT_NOT_FOUND = "acceptNotFound";

  /** Longer than the document service waits for its renderer, 45 seconds. */
  static final Timeout READ_TIMEOUT = Timeout.ofSeconds(60);

  /** At least the number of job threads, because a call waits for a free connection for minutes. */
  private static final int MAX_CONNECTIONS = 20;

  private static final CloseableHttpClient HTTP_CLIENT = client(READ_TIMEOUT);

  private final Destination patchbay;
  private final Destination backend;
  private final Destination registry;
  private final Destination documents;
  private final String apiKey;
  private final String internalToken;
  private final String registryToken;
  private final String documentsToken;

  public OutboundCredentialsInterceptor(
      @Qualifier("patchbayBaseUrl") String patchbayBaseUrl,
      @Qualifier("backendBaseUrl") String backendBaseUrl,
      @Qualifier("registryBaseUrl") String registryBaseUrl,
      @Qualifier("documentsBaseUrl") String documentsBaseUrl,
      @Value("${app.patchbay.api-key}") String apiKey,
      @Value("${app.backend.internal-token}") String internalToken,
      @Value("${app.registry.token}") String registryToken,
      @Value("${app.documents.token}") String documentsToken) {
    this.patchbay = Destination.of(patchbayBaseUrl, "/api/v1/integrations/");
    this.backend = Destination.of(backendBaseUrl, "/api/internal/");
    this.registry = Destination.of(registryBaseUrl, "/rpc/");
    this.documents = Destination.of(documentsBaseUrl, "/v1/");
    this.apiKey = apiKey;
    this.internalToken = internalToken;
    this.registryToken = registryToken;
    this.documentsToken = documentsToken;
  }

  @Override
  public void postInit(ProcessEngineConfigurationImpl configuration) {
    install();
  }

  /** Connectors is one object per JVM, so with several engines in tests the last installed wins. */
  public void install() {
    Connector<?> http = Connectors.getConnector(Connectors.HTTP_CONNECTOR_ID);
    List<ConnectorRequestInterceptor> interceptors = new ArrayList<>(http.getRequestInterceptors());
    interceptors.removeIf(OutboundCredentialsInterceptor.class::isInstance);
    interceptors.add(this);
    http.setRequestInterceptors(interceptors);
    useClientWithoutRedirects((AbstractHttpConnector<?, ?>) http);
  }

  // The timeouts are on the connection, because the connector replaces the request settings.
  static CloseableHttpClient client(Timeout readTimeout) {
    return HttpClients.custom()
        .useSystemProperties()
        .disableRedirectHandling()
        .setConnectionManager(
            PoolingHttpClientConnectionManagerBuilder.create()
                .useSystemProperties()
                .setMaxConnPerRoute(MAX_CONNECTIONS)
                .setMaxConnTotal(MAX_CONNECTIONS * 2)
                .setDefaultConnectionConfig(
                    ConnectionConfig.custom()
                        .setConnectTimeout(Timeout.ofSeconds(5))
                        .setSocketTimeout(readTimeout)
                        .build())
                .build())
        .build();
  }

  // On the client, so a connector's redirectsEnabled option cannot undo it.
  private static synchronized void useClientWithoutRedirects(AbstractHttpConnector<?, ?> http) {
    if (http.getHttpClient() == HTTP_CLIENT) {
      return;
    }
    CloseableHttpClient replaced = http.getHttpClient();
    http.setHttpClient(HTTP_CLIENT);
    if (replaced != null) {
      replaced.close(CloseMode.GRACEFUL);
    }
  }

  @Override
  public Object handleInvocation(ConnectorInvocation invocation) throws Exception {
    if (invocation.getTarget() instanceof HttpRequest request) {
      CREDENTIAL_HEADERS.forEach(request::removeHeaders);
      credentialFor(target(request)).ifPresent(h -> request.setHeader(h.getKey(), h.getValue()));
    }
    Object response = invocation.proceed();
    // The http-connector would hand a refusal to the process as an ordinary answer.
    if (response instanceof ClassicHttpResponse answer
        && answer.getCode() >= 300
        && !(answer.getCode() == 404 && acceptsNotFound(invocation))) {
      int status = answer.getCode();
      answer.close();
      throw new IllegalStateException(
          "Outbound call to "
              + describe(invocation.getTarget())
              + " answered "
              + status
              + (status < 400 ? "; connector calls do not follow a redirect (docs/cib7.md)" : ""));
    }
    return response;
  }

  /**
   * The one credential a request may carry. The caller first removes all {@link
   * #CREDENTIAL_HEADERS}.
   */
  public Optional<Map.Entry<String, String>> credentialFor(URI target) {
    URI normalized = target == null ? null : target.normalize();
    if (patchbay.matches(normalized)) {
      return Optional.of(Map.entry(API_KEY_HEADER, apiKey));
    }
    if (backend.matches(normalized)) {
      return Optional.of(Map.entry(INTERNAL_TOKEN_HEADER, internalToken));
    }
    if (registry.matches(normalized)) {
      return Optional.of(Map.entry(AUTHORIZATION_HEADER, "Bearer " + registryToken));
    }
    if (documents.matches(normalized)) {
      return Optional.of(Map.entry(AUTHORIZATION_HEADER, "Bearer " + documentsToken));
    }
    return Optional.empty();
  }

  private static boolean acceptsNotFound(ConnectorInvocation invocation) {
    ConnectorRequest<?> request = invocation.getRequest();
    return request != null
        && "true".equals(String.valueOf((Object) request.getRequestParameter(ACCEPT_NOT_FOUND)));
  }

  /** Without the query, which can carry a personal code. */
  private static String describe(Object target) {
    if (!(target instanceof HttpRequest request)) {
      return "an outbound target";
    }
    URI uri = target(request);
    if (uri == null || uri.getHost() == null) {
      return request.getMethod() + " (unparsable URI)";
    }
    return request.getMethod()
        + " "
        + uri.getScheme()
        + "://"
        + uri.getHost()
        + (uri.getPort() == -1 ? "" : ":" + uri.getPort())
        + uri.getRawPath();
  }

  private static URI target(HttpRequest request) {
    try {
      return request.getUri().normalize();
    } catch (URISyntaxException | IllegalArgumentException e) {
      return null;
    }
  }

  /**
   * Compared as a parsed origin and path, never as a string prefix, which {@code
   * http://backend:8085@evil/} would pass.
   */
  private record Destination(String scheme, String host, int port, String pathPrefix) {

    static Destination of(String baseUrl, String prefix) {
      URI base = URI.create(baseUrl).normalize();
      if (base.getHost() == null || base.getScheme() == null || base.getUserInfo() != null) {
        throw new IllegalStateException("Not a plain http(s) base URL: " + baseUrl);
      }
      String basePath = base.getRawPath() == null ? "" : base.getRawPath().replaceAll("/+$", "");
      String scheme = base.getScheme().toLowerCase(Locale.ROOT);
      return new Destination(
          scheme,
          base.getHost().toLowerCase(Locale.ROOT),
          effectivePort(scheme, base.getPort()),
          basePath + prefix);
    }

    boolean matches(URI uri) {
      if (uri == null
          || uri.getScheme() == null
          || uri.getHost() == null
          || uri.getUserInfo() != null
          || uri.getRawPath() == null) {
        return false;
      }
      String uriScheme = uri.getScheme().toLowerCase(Locale.ROOT);
      return uriScheme.equals(scheme)
          && uri.getHost().toLowerCase(Locale.ROOT).equals(host)
          && effectivePort(uriScheme, uri.getPort()) == port
          && uri.getRawPath().startsWith(pathPrefix);
    }

    private static int effectivePort(String scheme, int port) {
      if (port != -1) {
        return port;
      }
      return "https".equals(scheme) ? 443 : 80;
    }
  }
}
