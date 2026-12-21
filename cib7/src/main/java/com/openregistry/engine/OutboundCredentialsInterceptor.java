package com.openregistry.engine;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.HttpRequest;
import org.apache.hc.core5.io.CloseMode;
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
 * Attaches each outbound credential only to the destination it belongs to (docs/cib7.md,
 * docs/security.md rule 9): {@code X-API-Key} to Patchbay's integration API, {@code
 * X-Internal-Token} to the backend's {@code /api/internal/}, {@code Authorization: Bearer} with the
 * engine's token to the domain registry's {@code /rpc/}, and none of them anywhere else.
 *
 * <p>Applied centrally rather than as a BPMN header so no template ever holds a secret and no pack
 * can point one at a host of its choosing. All three headers are removed from every request first,
 * so a header a BPMN connector set is replaced on the right destination and dropped on every other
 * one. Destinations are compared as parsed origins (scheme, host, effective port) and a path with
 * its dot segments removed, never as string prefixes: {@code http://backend:8085.evil/} has no
 * valid port and so no host, and {@code http://backend:8085@evil/} has the host {@code evil}.
 *
 * <p>The choice is made on the first request only, and HttpClient 5 copies a request's headers onto
 * a redirect it follows, so this plugin also gives the http-connector a client that follows no
 * redirect. Any answer of 300 or above, a redirect or a refusal, becomes a failed call instead of a
 * normal response; only a connector with the input {@value #ACCEPT_NOT_FOUND} {@code true} gets a
 * 404 back as an answer.
 *
 * <p>The Spring Boot starter registers the Connect plugin itself; this class is also an engine
 * plugin only to attach itself to the http-connector, which the Connect plugin loads in its {@code
 * preInit}, before any plugin's {@code postInit} runs.
 */
@Component
public class OutboundCredentialsInterceptor extends AbstractProcessEnginePlugin
    implements ConnectorRequestInterceptor {

  public static final String API_KEY_HEADER = "X-API-Key";
  public static final String INTERNAL_TOKEN_HEADER = "X-Internal-Token";
  public static final String AUTHORIZATION_HEADER = "Authorization";

  /** Every header that carries one of the engine's credentials. */
  public static final List<String> CREDENTIAL_HEADERS =
      List.of(API_KEY_HEADER, INTERNAL_TOKEN_HEADER, AUTHORIZATION_HEADER);

  /** Connector input that lets a 404 reach the process as an answer. */
  public static final String ACCEPT_NOT_FOUND = "acceptNotFound";

  private static final CloseableHttpClient NO_REDIRECTS =
      HttpClients.custom().useSystemProperties().disableRedirectHandling().build();

  private final Destination patchbay;
  private final Destination backend;
  private final Destination registry;
  private final String apiKey;
  private final String internalToken;
  private final String registryToken;

  public OutboundCredentialsInterceptor(
      @Qualifier("patchbayBaseUrl") String patchbayBaseUrl,
      @Qualifier("backendBaseUrl") String backendBaseUrl,
      @Qualifier("registryBaseUrl") String registryBaseUrl,
      @Value("${app.patchbay.api-key}") String apiKey,
      @Value("${app.backend.internal-token}") String internalToken,
      @Value("${app.registry.token}") String registryToken) {
    this.patchbay = Destination.of(patchbayBaseUrl, "/api/v1/integrations/");
    this.backend = Destination.of(backendBaseUrl, "/api/internal/");
    this.registry = Destination.of(registryBaseUrl, "/rpc/");
    this.apiKey = apiKey;
    this.internalToken = internalToken;
    this.registryToken = registryToken;
  }

  @Override
  public void postInit(ProcessEngineConfigurationImpl configuration) {
    install();
  }

  /**
   * Makes this the http-connector's credentials interceptor. Connectors is one JVM-wide object, so
   * of several engines in one JVM (tests) the last one installed holds it.
   */
  public void install() {
    Connector<?> http = Connectors.getConnector(Connectors.HTTP_CONNECTOR_ID);
    List<ConnectorRequestInterceptor> interceptors = new ArrayList<>(http.getRequestInterceptors());
    interceptors.removeIf(OutboundCredentialsInterceptor.class::isInstance);
    interceptors.add(this);
    http.setRequestInterceptors(interceptors);
    useClientWithoutRedirects((AbstractHttpConnector<?, ?>) http);
  }

  // On the client rather than per request, so a connector's redirectsEnabled option cannot undo it.
  private static synchronized void useClientWithoutRedirects(AbstractHttpConnector<?, ?> http) {
    if (http.getHttpClient() == NO_REDIRECTS) {
      return;
    }
    CloseableHttpClient replaced = http.getHttpClient();
    http.setHttpClient(NO_REDIRECTS);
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
    // The http-connector hands every status to the process as an ordinary answer, so a refused
    // mail-send or an unfollowed redirect would pass silently; both fail the call instead.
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
   * The one credential header a request to {@code target} carries, or none. Every outbound client
   * of the engine removes all {@link #CREDENTIAL_HEADERS} first and then adds only this one.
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
    return Optional.empty();
  }

  /**
   * A registry read whose "not found" is a flag sets the connector input {@value
   * #ACCEPT_NOT_FOUND}.
   */
  private static boolean acceptsNotFound(ConnectorInvocation invocation) {
    ConnectorRequest<?> request = invocation.getRequest();
    return request != null
        && "true".equals(String.valueOf((Object) request.getRequestParameter(ACCEPT_NOT_FOUND)));
  }

  /** Method, origin and path only: a query can carry a personal code (person-read?key=...). */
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

  /** A configured base URL's origin plus the path prefix under it that carries the credential. */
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
