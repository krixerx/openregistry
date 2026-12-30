package com.openregistry.documents.rendering;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The QR code and rosette of a certificate as SVG, drawn only from numbers and a checked colour.
 * The template gives them their alternative texts.
 */
public final class DocumentMarks {

  private static final Pattern HEX = Pattern.compile("^#[0-9a-fA-F]{6}$");
  private static final int QUIET_ZONE = 4;

  private DocumentMarks() {}

  public static boolean isColour(String value) {
    return value != null && HEX.matcher(value).matches();
  }

  /** No error may name the address: it carries the token. */
  static String qr(String url) {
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
    return "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 "
        + size
        + " "
        + size
        + "\" shape-rendering=\"crispEdges\"><path fill=\"#ffffff\""
        + " d=\"M0 0h"
        + size
        + "v"
        + size
        + "h-"
        + size
        + "z\"/><path fill=\"#000000\" d=\""
        + dark
        + "\"/></svg>";
  }

  static String rosette(String seed, String colour) {
    if (seed == null || seed.isBlank()) {
      throw new IllegalArgumentException("A rosette needs a seed");
    }
    if (!isColour(colour)) {
      throw new IllegalArgumentException("A rosette's colour is #rrggbb");
    }
    StringBuilder svg =
        new StringBuilder(
            "<svg xmlns=\"http://www.w3.org/2000/svg\"" + " viewBox=\"-100 -100 200 200\">");
    circle(svg, RosettePaths.DISC_RADIUS, colour);
    svg.append("<g fill=\"none\" stroke=\"#ffffff\" stroke-width=\"0.5\">");
    for (String ring : RosettePaths.of(seed)) {
      svg.append("<path d=\"").append(ring).append("\"/>");
    }
    svg.append("</g>");
    circle(svg, RosettePaths.CENTRE_RADIUS, colour);
    return svg.append("</svg>").toString();
  }

  private static void circle(StringBuilder svg, int radius, String colour) {
    svg.append("<circle r=\"").append(radius).append("\" fill=\"").append(colour).append("\"/>");
  }
}
