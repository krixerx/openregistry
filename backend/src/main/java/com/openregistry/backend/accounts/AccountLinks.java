package com.openregistry.backend.accounts;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * The {@code account_link} table: which account a personal code belongs to, and whether that
 * person's assisted cases have been moved to it. Every state change is a conditional write whose
 * row count decides, never a read followed by a write.
 */
@Repository
public class AccountLinks {

  /** A claim older than this is taken to belong to a request that died while linking. */
  static final Duration CLAIM_TIMEOUT = Duration.ofMinutes(5);

  /** How long a failed run waits before a later request may try again. */
  static final Duration RETRY_AFTER = Duration.ofMinutes(1);

  private final JdbcTemplate jdbc;

  public AccountLinks(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  /** The account the code is linked to, if any. */
  public Optional<String> usernameOf(String personalCode) {
    List<String> names =
        jdbc.queryForList(
            "select username from account_link where personal_code = ?",
            String.class,
            personalCode);
    return names.stream().findFirst();
  }

  /** Records the link; {@code false} when the code already has one, to this account or another. */
  boolean insert(String personalCode, String username, Instant now) {
    try {
      return jdbc.update(
              "insert into account_link (personal_code, username, created_at) values (?, ?, ?)",
              personalCode,
              username,
              Timestamp.from(now))
          == 1;
    } catch (DuplicateKeyException e) {
      return false;
    }
  }

  /**
   * Takes the linking work for this code and account, unless done or claimed by another request.
   */
  boolean claim(String personalCode, String username, Instant now) {
    return jdbc.update(
            "update account_link set linking_started_at = ? where personal_code = ?"
                + " and username = ? and linked_at is null"
                + " and (linking_started_at is null or linking_started_at < ?)",
            Timestamp.from(now),
            personalCode,
            username,
            Timestamp.from(now.minus(CLAIM_TIMEOUT)))
        == 1;
  }

  boolean isLinked(String personalCode, String username) {
    Integer linked =
        jdbc.queryForObject(
            "select count(*) from account_link where personal_code = ? and username = ?"
                + " and linked_at is not null",
            Integer.class,
            personalCode,
            username);
    return linked != null && linked > 0;
  }

  /** Marks the link done, unless the caller's claim was reopened or taken in the meantime. */
  void done(String personalCode, Instant claimedAt, Instant now) {
    jdbc.update(
        "update account_link set linked_at = ? where personal_code = ? and linking_started_at = ?",
        Timestamp.from(now),
        personalCode,
        Timestamp.from(claimedAt));
  }

  /**
   * Gives up a failed claim, but only the caller's own: a run that outlived {@link #CLAIM_TIMEOUT}
   * may have been reclaimed. The claim is dated back so the next one is possible after {@link
   * #RETRY_AFTER}, not on the very next request.
   */
  void release(String personalCode, Instant claimedAt) {
    jdbc.update(
        "update account_link set linking_started_at = ? where personal_code = ?"
            + " and linking_started_at = ? and linked_at is null",
        Timestamp.from(claimedAt.minus(CLAIM_TIMEOUT).plus(RETRY_AFTER)),
        personalCode,
        Timestamp.from(claimedAt));
  }

  /** Marks the link as not done, so the account's next request moves the person's cases again. */
  void reopen(String personalCode) {
    jdbc.update(
        "update account_link set linked_at = null, linking_started_at = null"
            + " where personal_code = ?",
        personalCode);
  }
}
