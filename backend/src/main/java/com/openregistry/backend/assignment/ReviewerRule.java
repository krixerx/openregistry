package com.openregistry.backend.assignment;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Ranks reviewers by who would finish a new task first: open tasks plus this one, divided by tasks
 * done per day. One without a pace gets the average.
 */
public final class ReviewerRule {

  public record Reviewer(
      String username, int open, long completed, boolean available, int maxOpen) {}

  /** Best first; empty when nobody fits. */
  public record Ranking(List<String> ranked, String reason) {}

  static final double FALLBACK_PER_DAY = 1.0;

  private ReviewerRule() {}

  public static Ranking rank(List<Reviewer> reviewers, int windowDays) {
    double fallback =
        reviewers.stream()
            .filter(r -> r.completed() > 0)
            .mapToDouble(r -> (double) r.completed() / windowDays)
            .average()
            .orElse(FALLBACK_PER_DAY);
    record Scored(Reviewer reviewer, double perDay, double days) {}
    List<Scored> eligible = new ArrayList<>();
    List<String> skipped = new ArrayList<>();
    for (Reviewer r : reviewers) {
      if (!r.available()) {
        skipped.add(r.username() + " (away)");
      } else if (r.open() >= r.maxOpen()) {
        skipped.add(r.username() + " (" + r.open() + " open, maximum " + r.maxOpen() + ")");
      } else {
        double perDay = r.completed() > 0 ? (double) r.completed() / windowDays : fallback;
        eligible.add(new Scored(r, perDay, (r.open() + 1) / perDay));
      }
    }
    eligible.sort(
        Comparator.comparingDouble(Scored::days)
            .thenComparingInt(s -> s.reviewer().open())
            .thenComparing(s -> s.reviewer().username()));
    StringBuilder reason = new StringBuilder();
    if (eligible.isEmpty()) {
      reason.append("nobody fits, the task stays with the group");
    } else {
      Scored best = eligible.getFirst();
      reason.append(
          String.format(
              Locale.ROOT,
              "%s: %d open, %.2f done per day over %d days%s, expected in %.1f days",
              best.reviewer().username(),
              best.reviewer().open(),
              best.perDay(),
              windowDays,
              best.reviewer().completed() > 0 ? "" : " (none done, average assumed)",
              best.days()));
      for (Scored other : eligible.subList(1, Math.min(eligible.size(), 4))) {
        reason.append(
            String.format(
                Locale.ROOT,
                "; %s expected in %.1f days",
                other.reviewer().username(),
                other.days()));
      }
    }
    if (!skipped.isEmpty()) {
      reason.append("; skipped ").append(String.join(", ", skipped));
    }
    return new Ranking(
        eligible.stream().map(s -> s.reviewer().username()).toList(), reason.toString());
  }
}
