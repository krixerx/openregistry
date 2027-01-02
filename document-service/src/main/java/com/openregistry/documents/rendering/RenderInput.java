package com.openregistry.documents.rendering;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Builds what a template reads: the caller's data under {@code data}, and beside it what only this
 * service sets. A certificate's token becomes the QR code and is left out.
 */
@Component
public class RenderInput {

  private final Brand brand;
  private final String portal;
  private final JsonMapper jsonMapper;

  public RenderInput(
      Brand brand, @Value("${app.portal-url}") String portal, JsonMapper jsonMapper) {
    this.brand = brand;
    this.portal = portal.replaceAll("/+$", "");
    this.jsonMapper = jsonMapper;
  }

  /**
   * {@code reference} is the owner's id and the seed of the rosette, which the portal draws from
   * the same value. {@code markColour} is null for a document without marks.
   */
  public ObjectNode build(String reference, String language, String markColour, JsonNode data) {
    ObjectNode input = jsonMapper.createObjectNode();
    JsonNode shown = data.deepCopy();
    JsonNode token =
        shown.get("certificate") instanceof ObjectNode certificate
            ? certificate.remove("token")
            : null;
    input.set("data", shown);
    input.put("reference", reference);
    input.put("portal", portal);
    ObjectNode shownBrand = input.putObject("brand");
    shownBrand.put("name", brand.name(language));
    Brand.Logo logo = brand.logo();
    if (logo == null) {
      shownBrand.putNull("logo");
    } else {
      ObjectNode image = shownBrand.putObject("logo");
      image.put("format", logo.format());
      ArrayNode bytes = image.putArray("bytes");
      for (byte b : logo.content()) {
        bytes.add(Byte.toUnsignedInt(b));
      }
    }
    if (markColour != null) {
      ObjectNode marks = input.putObject("marks");
      marks.put(
          "qr",
          DocumentMarks.qr(
              portal + "/verify/" + URLEncoder.encode(token.asString(), StandardCharsets.UTF_8)));
      marks.put("rosette", DocumentMarks.rosette(reference, markColour));
    }
    return input;
  }
}
