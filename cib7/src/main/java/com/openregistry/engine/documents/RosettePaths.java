package com.openregistry.engine.documents;

import java.util.ArrayList;
import java.util.List;

/**
 * The fine geometry of a case's rosette, the same as the portal's {@code rosettePaths.ts}; both are
 * checked against {@code rosette-vectors.json}, so the paper and the page show one shape.
 */
final class RosettePaths {

  static final int DISC_RADIUS = 99;
  static final int CENTRE_RADIUS = 27;

  private static final int RINGS = 4;
  private static final int FIRST_RADIUS = 86;
  private static final int RING_STEP = 16;
  private static final double WAVE = 9.5;
  private static final int BITS_PER_RING = 6;
  private static final int FIRST_RING_SHAPES = 1 << BITS_PER_RING;
  private static final int STRANDS = 9;
  private static final int POINTS_PER_LOBE = 14;

  private RosettePaths() {}

  /** One SVG path per ring, outermost first, each made of several closed waves. */
  static List<String> of(String seed) {
    int shape = shapeBits(seed);
    List<String> rings = new ArrayList<>();
    for (int ring = 0; ring < RINGS; ring++) {
      rings.add(ring(shape >>> (ring * BITS_PER_RING), ring));
    }
    return rings;
  }

  private static String ring(int bits, int ring) {
    int lobes = 14 - ring * 2 + (bits & 7);
    int pinches = (bits >>> 3) & 3;
    double turn = ((bits >>> 5) & 1) * (Math.PI / 4);
    int radius = FIRST_RADIUS - ring * RING_STEP;
    int points = lobes * POINTS_PER_LOBE;
    StringBuilder path = new StringBuilder();
    for (int strand = 0; strand < STRANDS; strand++) {
      double phase = strand * 2 * Math.PI / STRANDS;
      for (int i = 0; i < points; i++) {
        double angle = (double) i / points * 2 * Math.PI;
        double r =
            radius + WAVE * Math.sin(lobes * angle + phase) * Math.cos(pinches * angle + turn);
        path.append(i == 0 ? 'M' : 'L')
            .append(tenths(r * Math.cos(angle)))
            .append(' ')
            .append(tenths(r * Math.sin(angle)));
      }
      path.append('Z');
    }
    return path.toString();
  }

  private static int shapeBits(String seed) {
    int fnv = 0x811c9dc5;
    int polynomial = 0;
    for (int i = 0; i < seed.length(); i++) {
      int code = seed.charAt(i);
      fnv = (fnv ^ code) * 0x01000193;
      polynomial = (polynomial * 31 + code) % FIRST_RING_SHAPES;
    }
    return (fnv & -FIRST_RING_SHAPES) | polynomial;
  }

  private static double tenths(double value) {
    return Math.round(value * 10) / 10.0;
  }
}
