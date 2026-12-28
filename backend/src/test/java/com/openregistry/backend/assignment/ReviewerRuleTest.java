package com.openregistry.backend.assignment;

import static org.assertj.core.api.Assertions.assertThat;

import com.openregistry.backend.assignment.ReviewerRule.Reviewer;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Which reviewer the rule ranks first, and why. */
class ReviewerRuleTest {

  @Test
  void theReviewerExpectedToFinishSoonestComesFirst() {
    // fast: 3 open at 2 a day = 2 days; slow: none open at 1 in 7 days = 7 days.
    ReviewerRule.Ranking ranking =
        ReviewerRule.rank(
            List.of(new Reviewer("slow", 0, 2, true, 20), new Reviewer("fast", 3, 28, true, 20)),
            14);

    assertThat(ranking.ranked()).containsExactly("fast", "slow");
    assertThat(ranking.reason())
        .startsWith("fast: 3 open, 2.00 done per day over 14 days, expected in 2.0 days")
        .contains("; slow expected in 7.0 days");
  }

  @Test
  void anAbsentReviewerAndOneAtTheirMaximumAreSkipped() {
    ReviewerRule.Ranking ranking =
        ReviewerRule.rank(
            List.of(
                new Reviewer("away", 0, 50, false, 20),
                new Reviewer("full", 5, 50, true, 5),
                new Reviewer("left", 9, 1, true, 20)),
            14);

    assertThat(ranking.ranked()).containsExactly("left");
    assertThat(ranking.reason()).endsWith("; skipped away (away), full (5 open, maximum 5)");
  }

  @Test
  void nobodyFitsLeavesTheTaskWithTheGroup() {
    ReviewerRule.Ranking ranking =
        ReviewerRule.rank(List.of(new Reviewer("away", 0, 3, false, 20)), 14);

    assertThat(ranking.ranked()).isEmpty();
    assertThat(ranking.reason())
        .isEqualTo("nobody fits, the task stays with the group; skipped away (away)");
  }

  @Test
  void aNewReviewerIsGivenTheOthersAveragePace() {
    // The others average 1.5 a day, so the new reviewer with nothing open beats the one with 5.
    ReviewerRule.Ranking ranking =
        ReviewerRule.rank(
            List.of(
                new Reviewer("busy", 5, 14, true, 20),
                new Reviewer("other", 8, 28, true, 20),
                new Reviewer("new", 0, 0, true, 20)),
            14);

    assertThat(ranking.ranked().getFirst()).isEqualTo("new");
    assertThat(ranking.reason()).contains("1.50 done per day over 14 days (none done, average");
  }

  @Test
  void withNoPaceAnywhereTheLeastLoadedWinsAndTiesGoByName() {
    ReviewerRule.Ranking ranking =
        ReviewerRule.rank(
            List.of(
                new Reviewer("b", 1, 0, true, 20),
                new Reviewer("c", 0, 0, true, 20),
                new Reviewer("a", 0, 0, true, 20)),
            14);

    assertThat(ranking.ranked()).containsExactly("a", "c", "b");
  }
}
