package com.openregistry.engine.documents;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import freemarker.core.HTMLOutputFormat;
import freemarker.core.TemplateHTMLOutputModel;
import freemarker.template.TemplateModelException;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The marks a certificate carries for checking it, as {@code marks} in a document. Both are SVG
 * drawn only from numbers and a checked colour, so they are handed over as markup that {@code
 * .ftlh} does not escape.
 */
public final class DocumentMarks {

  private static final Pattern HEX = Pattern.compile("^#[0-9a-fA-F]{6}$");
  private static final int QUIET_ZONE = 4;

  /** The address as a QR code with its quiet zone. No failure names it: it carries the token. */
  public TemplateHTMLOutputModel qr(String url) throws TemplateModelException {
    if (url == null || url.isBlank()) {
      throw new IllegalArgumentException("A QR code needs an address");
    }
    BitMatrix code;
    try {
      code =
          new QRCodeWriter()
              .encode(
                  url,
                  BarcodeFormat.QR_CODE,
                  0,
                  0,
                  Map.of(
                      EncodeHintType.ERROR_CORRECTION,
                      ErrorCorrectionLevel.M,
                      EncodeHintType.MARGIN,
                      QUIET_ZONE));
    } catch (WriterException e) {
      throw new IllegalArgumentException("The address does not fit in a QR code");
    }
    int size = code.getWidth();
    StringBuilder dark = new StringBuilder();
    for (int y = 0; y < size; y++) {
      for (int x = 0; x < size; x++) {
        int start = x;
        while (x < size && code.get(x, y)) {
          x++;
        }
        if (x > start) {
          int run = x - start;
          dark.append('M').append(start).append(' ').append(y);
          dark.append('h').append(run).append("v1h-").append(run).append('z');
        }
      }
    }
    return HTMLOutputFormat.INSTANCE.fromMarkup(
        "<svg class=\"qr\" xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 "
            + size
            + " "
            + size
            + "\" shape-rendering=\"crispEdges\" aria-hidden=\"true\"><path fill=\"#ffffff\""
            + " d=\"M0 0h"
            + size
            + "v"
            + size
            + "h-"
            + size
            + "z\"/><path fill=\"#000000\" d=\""
            + dark
            + "\"/></svg>");
  }

  /** The case's rosette as the portal draws it when approved: a sealed disc, without an icon. */
  public TemplateHTMLOutputModel rosette(String seed, String colour) throws TemplateModelException {
    if (seed == null || seed.isBlank()) {
      throw new IllegalArgumentException("A rosette needs a seed");
    }
    if (colour == null || !HEX.matcher(colour).matches()) {
      throw new IllegalArgumentException("A rosette's colour is #rrggbb");
    }
    StringBuilder svg =
        new StringBuilder(
            "<svg class=\"rosette\" xmlns=\"http://www.w3.org/2000/svg\""
                + " viewBox=\"-100 -100 200 200\" aria-hidden=\"true\">");
    circle(svg, RosettePaths.DISC_RADIUS, colour);
    svg.append("<g fill=\"none\" stroke=\"#ffffff\" stroke-width=\"0.5\">");
    for (String ring : RosettePaths.of(seed)) {
      svg.append("<path d=\"").append(ring).append("\"/>");
    }
    svg.append("</g>");
    circle(svg, RosettePaths.CENTRE_RADIUS, colour);
    return HTMLOutputFormat.INSTANCE.fromMarkup(svg.append("</svg>").toString());
  }

  private static void circle(StringBuilder svg, int radius, String colour) {
    svg.append("<circle r=\"").append(radius).append("\" fill=\"").append(colour).append("\"/>");
  }
}
