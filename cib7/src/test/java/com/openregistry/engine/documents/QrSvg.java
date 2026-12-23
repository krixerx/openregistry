package com.openregistry.engine.documents;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.ReaderException;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import java.util.Arrays;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Draws the QR code SVG found in a document into pixels and reads it back, as a phone would. */
public final class QrSvg {

  private static final Pattern SVG =
      Pattern.compile("<svg class=\"qr\"[^>]* viewBox=\"0 0 (\\d+) \\1\".*?</svg>");
  private static final Pattern DARK = Pattern.compile("fill=\"#000000\" d=\"([^\"]*)\"");
  private static final Pattern RUN = Pattern.compile("M(\\d+) (\\d+)h(\\d+)v1h-\\3z");
  private static final int SCALE = 8;

  private QrSvg() {}

  public static String decode(String html) {
    Matcher svg = SVG.matcher(html);
    if (!svg.find()) {
      throw new AssertionError("no QR code SVG in the document");
    }
    int size = Integer.parseInt(svg.group(1)) * SCALE;
    int[] pixels = new int[size * size];
    Arrays.fill(pixels, 0xffffff);
    Matcher dark = DARK.matcher(svg.group());
    if (!dark.find()) {
      throw new AssertionError("the QR code has no dark modules");
    }
    Matcher run = RUN.matcher(dark.group(1));
    while (run.find()) {
      int x = Integer.parseInt(run.group(1)) * SCALE;
      int y = Integer.parseInt(run.group(2)) * SCALE;
      int width = Integer.parseInt(run.group(3)) * SCALE;
      for (int row = y; row < y + SCALE; row++) {
        Arrays.fill(pixels, row * size + x, row * size + x + width, 0);
      }
    }
    try {
      return read(pixels, size, DecodeHintType.TRY_HARDER);
    } catch (ReaderException searching) {
      try {
        return read(pixels, size, DecodeHintType.PURE_BARCODE);
      } catch (ReaderException e) {
        throw new AssertionError("the QR code does not read back", e);
      }
    }
  }

  /**
   * ZXing's search for the finder patterns misses about 1 in 150 correct codes when the image is
   * perfectly straight and sharp; the same codes read at an angle, and as a pure barcode.
   */
  private static String read(int[] pixels, int size, DecodeHintType hint) throws ReaderException {
    return new QRCodeReader()
        .decode(
            new BinaryBitmap(new HybridBinarizer(new RGBLuminanceSource(size, size, pixels))),
            Map.of(hint, true))
        .getText();
  }
}
