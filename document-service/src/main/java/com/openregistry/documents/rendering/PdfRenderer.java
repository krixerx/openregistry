package com.openregistry.documents.rendering;

import java.io.IOException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Turns a template and its input into a PDF. The only class that knows pdfgenrs. */
@Component
public class PdfRenderer {

  private static final String TEMPLATES = "openregistry";
  private static final Pattern ERROR_TYPE = Pattern.compile("urn:pdfgenrs:error:([a-z-]{1,40})");
  private static final byte[] PDF = {'%', 'P', 'D', 'F', '-'};

  private final RestClient restClient;
  private final JsonMapper jsonMapper;

  public PdfRenderer(@Value("${app.renderer-url}") String url, JsonMapper jsonMapper) {
    HttpClient http =
        HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(3))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(http);
    // It waits up to 10 seconds for a free place and 30 for the document.
    requests.setReadTimeout(Duration.ofSeconds(45));
    this.restClient = RestClient.builder().baseUrl(url).requestFactory(requests).build();
    this.jsonMapper = jsonMapper;
  }

  public byte[] render(String templateFile, JsonNode input) {
    try {
      return restClient
          .post()
          .uri("/api/v1/genpdf/{app}/{template}", TEMPLATES, templateFile)
          .contentType(MediaType.APPLICATION_JSON)
          .body(jsonMapper.writeValueAsBytes(input))
          .exchange((request, response) -> pdf(response));
    } catch (ResourceAccessException e) {
      throw new RenderFailedException("no-answer", true);
    }
  }

  private byte[] pdf(ClientHttpResponse response) throws IOException {
    HttpStatusCode status = response.getStatusCode();
    byte[] body = response.getBody().readAllBytes();
    if (status.value() == 200) {
      if (!startsAsPdf(body)) {
        throw new RenderFailedException("not-a-pdf", false);
      }
      return body;
    }
    throw new RenderFailedException(
        status.value() + " " + type(body), status.value() == 408 || status.value() == 503);
  }

  private static boolean startsAsPdf(byte[] body) {
    if (body.length < PDF.length) {
      return false;
    }
    for (int i = 0; i < PDF.length; i++) {
      if (body[i] != PDF[i]) {
        return false;
      }
    }
    return true;
  }

  /** The rest of the answer can hold text of the document, so nothing else is read. */
  private String type(byte[] body) {
    try {
      var type = ERROR_TYPE.matcher(jsonMapper.readTree(body).path("type").asString(""));
      return type.matches() ? type.group(1) : "unknown";
    } catch (JacksonException e) {
      return "unknown";
    }
  }
}
