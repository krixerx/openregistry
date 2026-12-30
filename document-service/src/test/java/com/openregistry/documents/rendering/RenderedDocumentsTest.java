package com.openregistry.documents.rendering;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.ReaderException;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import com.openregistry.documents.Examples;
import com.openregistry.documents.records.DocumentCategories;
import com.openregistry.documents.templates.DocumentTemplate;
import com.openregistry.documents.templates.DocumentTemplates;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.documentinterchange.logicalstructure.PDStructureElement;
import org.apache.pdfbox.pdmodel.documentinterchange.logicalstructure.PDStructureNode;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.util.FileSystemUtils;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Every example in every language through the real renderer, with the input this service builds.
 * Started by document-renderer/test/run-tests.sh. The PDFs stay in target/rendered.
 */
@Tag("renderer")
class RenderedDocumentsTest {

  private static final String PORTAL = "https://portal.example";
  private static final String VERAPDF =
      "verapdf/cli:v1.30.4@sha256:63368707c56282f201d51c04b6697e0f25ba80fae48a855955cecb31512f2d88";
  private static final Path OUT = Path.of("target/rendered");
  private static final Map<String, byte[]> PDFS = new TreeMap<>();
  private static final JsonMapper JSON = new JsonMapper();

  private static GenericContainer<?> container;
  private static PdfRenderer renderer;
  private static RenderInput inputs;
  private static DocumentTemplates templates;

  private record Rendered(Examples example, String language) {

    @Override
    public String toString() {
      return example.name() + "." + language;
    }
  }

  @BeforeAll
  static void renderAll() throws IOException {
    container =
        new GenericContainer<>(DockerImageName.parse(System.getProperty("renderer.image")))
            .withExposedPorts(8080)
            .withCreateContainerCmdModifier(c -> c.getHostConfig().withReadonlyRootfs(true))
            .waitingFor(Wait.forHttp("/internal/is_ready"));
    container.start();
    renderer =
        new PdfRenderer(
            "http://" + container.getHost() + ":" + container.getFirstMappedPort(), JSON);
    inputs = new RenderInput(new Brand("branding", JSON), PORTAL, JSON);
    templates =
        new DocumentTemplates(
            "file:src/main/resources/documents/*.yaml",
            new DocumentCategories("classpath*:documents.json"),
            JSON);
    FileSystemUtils.deleteRecursively(OUT);
    Files.createDirectories(OUT);
    for (Rendered r : all().toList()) {
      byte[] pdf = render(r.example(), r.language(), r.example().data());
      PDFS.put(r.toString(), pdf);
      Files.write(OUT.resolve(r + ".pdf"), pdf);
    }
  }

  @AfterAll
  static void stop() {
    if (container != null) {
      container.stop();
    }
  }

  private static byte[] render(Examples example, String language, ObjectNode data) {
    DocumentTemplate template = templates.find(example.template()).orElseThrow();
    return renderer.render(
        template.file(language),
        inputs.build(example.ownerId(), language, template.markColour(), data));
  }

  static Stream<Rendered> all() throws IOException {
    return Examples.all().stream()
        .flatMap(
            e ->
                templates.find(e.template()).orElseThrow().languages().stream()
                    .sorted()
                    .map(l -> new Rendered(e, l)));
  }

  static Stream<Rendered> certificates() throws IOException {
    return all().filter(r -> r.example().data().has("certificate"));
  }

  private static PDDocument open(Rendered rendered) throws IOException {
    return Loader.loadPDF(PDFS.get(rendered.toString()));
  }

  /** Without white space, because a long value wraps. */
  private static String text(PDDocument pdf) throws IOException {
    return squeezed(new PDFTextStripper().getText(pdf));
  }

  private static String squeezed(String text) {
    return text.replaceAll("\\s+", "");
  }

  private static void collect(JsonNode node, List<String> texts) {
    if (node.isString()) {
      texts.add(node.asString());
    } else {
      node.values().forEach(child -> collect(child, texts));
    }
  }

  @ParameterizedTest
  @MethodSource("all")
  void everyTextOfTheDataIsShownAsEntered(Rendered rendered) throws IOException {
    ObjectNode data = rendered.example().data().deepCopy();
    if (data.get("certificate") instanceof ObjectNode certificate) {
      certificate.remove(List.of("token", "issuedOn"));
    }
    if (data.get("founder") instanceof ObjectNode founder) {
      founder.remove("residency");
    }
    List<String> expected = new ArrayList<>();
    collect(data, expected);
    rendered.example().request().get("texts").forEach(t -> expected.add(t.asString()));
    try (PDDocument pdf = open(rendered)) {
      String shown = text(pdf);
      // Readers differ in the order of Arabic words, so each word is looked for.
      for (String value : expected) {
        for (String word : value.split("\\s+")) {
          assertThat(shown).contains(word);
        }
      }
    }
  }

  @ParameterizedTest
  @MethodSource("all")
  void aDocumentHasATitleALanguageAndNoMorePagesThanExpected(Rendered rendered) throws IOException {
    try (PDDocument pdf = open(rendered)) {
      assertThat(pdf.getDocumentCatalog().getLanguage()).isEqualTo(rendered.language());
      assertThat(pdf.getDocumentInformation().getTitle()).isNotBlank();
      JsonNode pages = rendered.example().request().get("pages");
      if (pages != null) {
        assertThat(pdf.getNumberOfPages()).isEqualTo(pages.asInt());
      }
    }
  }

  @ParameterizedTest
  @MethodSource("certificates")
  void theOtherLanguageOfACertificateIsMarked(Rendered rendered) throws IOException {
    String other = "en".equals(rendered.language()) ? "es" : "en";
    try (PDDocument pdf = open(rendered)) {
      byte[] content = pdf.getPage(0).getContents().readAllBytes();
      assertThat(new String(content, StandardCharsets.ISO_8859_1)).contains("/Lang(" + other + ")");
    }
  }

  @ParameterizedTest
  @MethodSource("all")
  void everyImageHasATextAlternative(Rendered rendered) throws IOException {
    try (PDDocument pdf = open(rendered)) {
      List<String> alternatives = new ArrayList<>();
      figures(pdf.getDocumentCatalog().getStructureTreeRoot(), alternatives);
      assertThat(alternatives)
          .hasSize(rendered.example().data().has("certificate") ? 3 : 1)
          .allMatch(a -> a != null && !a.isBlank())
          .doesNotHaveDuplicates();
    }
  }

  private static void figures(PDStructureNode node, List<String> alternatives) {
    for (Object kid : node.getKids()) {
      if (kid instanceof PDStructureElement element) {
        if ("Figure".equals(element.getStructureType())) {
          alternatives.add(element.getAlternateDescription());
        }
        figures(element, alternatives);
      }
    }
  }

  @ParameterizedTest
  @MethodSource("certificates")
  void theQrCodeOpensTheVerificationPage(Rendered rendered) throws Exception {
    String token = rendered.example().data().at("/certificate/token").asString();
    try (PDDocument pdf = open(rendered)) {
      int last = pdf.getNumberOfPages() - 1;
      BufferedImage page = new PDFRenderer(pdf).renderImageWithDPI(last, 200);
      assertThat(qr(page)).isEqualTo(PORTAL + "/verify/" + token);
      assertThat(text(pdf)).doesNotContain(token);
      PDFTextStripper stripper = new PDFTextStripper();
      stripper.setStartPage(last + 1);
      assertThat(squeezed(stripper.getText(pdf)))
          .contains(rendered.example().data().at("/certificate/number").asString());
    }
  }

  private static String qr(BufferedImage page) throws ReaderException {
    int[] pixels = page.getRGB(0, 0, page.getWidth(), page.getHeight(), null, 0, page.getWidth());
    RGBLuminanceSource source = new RGBLuminanceSource(page.getWidth(), page.getHeight(), pixels);
    return new QRCodeReader()
        .decode(
            new BinaryBitmap(new HybridBinarizer(source)), Map.of(DecodeHintType.TRY_HARDER, true))
        .getText();
  }

  @Test
  void everyDocumentPassesTheAccessibilityAndArchiveStandards() throws Exception {
    try (GenericContainer<?> verapdf =
        new GenericContainer<>(DockerImageName.parse(VERAPDF))
            .withCreateContainerCmdModifier(c -> c.withEntrypoint("sleep", "600"))
            .withCopyFileToContainer(MountableFile.forHostPath(OUT), "/pdf")) {
      verapdf.start();
      for (String standard : List.of("ua1", "2a")) {
        ExecResult result =
            verapdf.execInContainer(
                "/opt/verapdf/verapdf", "-f", standard, "--format", "text", "-r", "/pdf");
        assertThat(result.getStdout().lines().filter(l -> l.startsWith("PASS ")))
            .as(standard + ": " + result.getStdout() + result.getStderr())
            .hasSize(PDFS.size());
      }
    }
  }

  @Test
  void aCharacterNoFontHasMakesNoDocument() throws IOException {
    Examples example = Examples.all().getFirst();
    ObjectNode data = example.data().deepCopy();
    ((ObjectNode) data.get("company")).put("name", "Bart \uD80C\uDC00");
    assertThatThrownBy(() -> render(example, "en", data))
        .isInstanceOf(RenderFailedException.class)
        .hasMessage("500 generation-failed");
  }
}
