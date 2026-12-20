package com.openregistry.backend.forms;

import java.io.IOException;
import java.net.URI;
import java.util.Locale;
import java.util.Objects;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;

/**
 * Adds the backend's domain registry token to a call of one of the registry's functions ({@code
 * /rpc/<name>} on its own origin) and removes any {@code Authorization} from every other call, so
 * the token cannot reach another host or path.
 */
class RegistryBearerInterceptor implements ClientHttpRequestInterceptor {

  static final String RPC_PATH = "/rpc/";

  private final URI base;
  private final String token;

  RegistryBearerInterceptor(String baseUrl, String token) {
    this.base = URI.create(baseUrl);
    this.token = token;
  }

  @Override
  public ClientHttpResponse intercept(
      HttpRequest request, byte[] body, ClientHttpRequestExecution execution) throws IOException {
    request.getHeaders().remove(HttpHeaders.AUTHORIZATION);
    if (isRegistryFunction(request.getURI())) {
      request.getHeaders().setBearerAuth(token);
    }
    return execution.execute(request, body);
  }

  boolean isRegistryFunction(URI uri) {
    String path = uri.getRawPath();
    return uri.getRawUserInfo() == null
        && uri.getRawQuery() == null
        && uri.getRawFragment() == null
        && sameText(uri.getScheme(), base.getScheme())
        && sameText(uri.getHost(), base.getHost())
        && port(uri) == port(base)
        && path != null
        && path.startsWith(RPC_PATH)
        && path.substring(RPC_PATH.length()).matches("[a-z][a-z0-9_]{0,62}");
  }

  private static boolean sameText(String a, String b) {
    return a != null && b != null && a.toLowerCase(Locale.ROOT).equals(b.toLowerCase(Locale.ROOT));
  }

  private static int port(URI uri) {
    if (uri.getPort() != -1) {
      return uri.getPort();
    }
    return Objects.equals(uri.getScheme(), "https") ? 443 : 80;
  }
}
