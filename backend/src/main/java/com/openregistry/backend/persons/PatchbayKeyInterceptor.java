package com.openregistry.backend.persons;

import java.io.IOException;
import java.net.URI;
import java.util.Locale;
import java.util.Objects;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;

/**
 * Adds Patchbay's {@code X-API-Key} to a call to one of its person integrations and removes it from
 * every other call, so the key cannot reach another host or another Patchbay path.
 */
class PatchbayKeyInterceptor implements ClientHttpRequestInterceptor {

  static final String HEADER = "X-API-Key";
  static final String PERSON_PATH = "/api/v1/integrations/person-";

  private final URI base;
  private final String key;

  PatchbayKeyInterceptor(String baseUrl, String key) {
    this.base = URI.create(baseUrl);
    this.key = key;
  }

  @Override
  public ClientHttpResponse intercept(
      HttpRequest request, byte[] body, ClientHttpRequestExecution execution) throws IOException {
    request.getHeaders().remove(HEADER);
    if (isPersonIntegration(request.getURI())) {
      request.getHeaders().set(HEADER, key);
    }
    return execution.execute(request, body);
  }

  boolean isPersonIntegration(URI uri) {
    String path = uri.getRawPath();
    return uri.getRawUserInfo() == null
        && uri.getRawQuery() == null
        && uri.getRawFragment() == null
        && sameText(uri.getScheme(), base.getScheme())
        && sameText(uri.getHost(), base.getHost())
        && port(uri) == port(base)
        && path != null
        && path.startsWith(PERSON_PATH)
        && path.substring(PERSON_PATH.length()).matches("[a-z]+(-[a-z]+)*");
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
