package com.openregistry.documents.rendering;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.ServerSocket;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** What the renderer is sent, and that a renderer that is away is a temporary failure. */
class RenderInputTest {

  private static final String CASE = "a1b2c3d4-e5f6-7890-abcd-ef1234567890";
  private static final JsonMapper JSON = new JsonMapper();

  private static ObjectNode input(String markColour) {
    ObjectNode data =
        (ObjectNode) JSON.readTree("{\"certificate\":{\"number\":\"EE1\",\"token\":\"secret\"}}");
    return new RenderInput(new Brand("branding", JSON), "https://portal.example", JSON)
        .build(CASE, "en", markColour, data);
  }

  /** The verification page draws it from the case's id. */
  @Test
  void theRosetteIsTheOneOfTheCaseInTheTemplatesColour() {
    assertThat(input("#16294a").at("/marks/rosette").asString())
        .isEqualTo(DocumentMarks.rosette(CASE, "#16294a"))
        .contains(RosettePaths.of(CASE))
        .contains("#16294a");
  }

  @Test
  void theTokenIsNeverSentAlsoWithoutMarks() {
    assertThat(input("#16294a").toString()).doesNotContain("secret");
    assertThat(input(null).toString()).doesNotContain("secret").contains("EE1");
  }

  @Test
  void aRendererThatIsNotThereIsATemporaryFailure() throws IOException {
    int port;
    try (ServerSocket free = new ServerSocket(0)) {
      port = free.getLocalPort();
    }
    PdfRenderer pdfRenderer = new PdfRenderer("http://127.0.0.1:" + port, JSON);
    assertThatThrownBy(() -> pdfRenderer.render("x", input(null)))
        .isInstanceOf(RenderFailedException.class)
        .hasMessage("no-answer");
  }
}
