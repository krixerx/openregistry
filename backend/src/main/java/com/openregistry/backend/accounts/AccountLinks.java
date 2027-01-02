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
 * Which account a personal code belongs to and whether its cases are moved. Every change is one
 * conditional write whose row count decides.
 */
@Repository
public class AccountLinks {

  /** After this the request that held the claim is taken for dead. */
  static final Duration CLAIM_TIMEOUT = Duration.ofMinutes(5);

  static final Duration RETRY_AFTER = Duration.ofMinutes(1);

  private final JdbcTemplate jdbcTemplate;

  public AccountLinks(JdbcTemplate jdbcTemplate) {
    this.jdbcTemplate = jdbcTemplate;
  }

  public Optional<String> usernameOf(String personalCode) {
    List<String> names =
        jdbcTemplate.queryForList(
            "select username from account_link where personal_code = ?",
            String.class,
            personalCode);
    return names.stream().findFirst();
  }

  /** False when the code already has an account. */
  boolean insert(String personalCode, String username, Instant now) {
    try {
      return jdbcTemplate.update(
              "insert into account_link (personal_code, username, created_at) values (?, ?, ?)",
              personalCode,
              username,
              Timestamp.from(now))
          == 1;
    } catch (DuplicateKeyException e) {
      return false;
    }
  }

  /** False when it is done or another request has it. */
  boolean claim(String personalCode, String username, Instant now) {
    return jdbcTemplate.update(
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
        jdbcTemplate.queryForObject(
            "select count(*) from account_link where personal_code = ? and username = ?"
                + " and linked_at is not null",
            Integer.class,
            personalCode,
            username);
    return linked != null && linked > 0;
  }

  /** False when the claim was taken over or the link was reopened meanwhile. */
  boolean done(String personalCode, Instant claimedAt, Instant now) {
    return jdbcTemplate.update(
            "update account_link set linked_at = ? where personal_code = ? and linking_started_at = ?",
            Timestamp.from(now),
            personalCode,
            Timestamp.from(claimedAt))
        == 1;
  }

  /**
   * Only the claim of this run, which may have been taken over. Dated back so that {@link
   * #RETRY_AFTER} passes before the next try.
   */
  void release(String personalCode, Instant claimedAt) {
    jdbcTemplate.update(
        "update account_link set linking_started_at = ? where personal_code = ?"
            + " and linking_started_at = ? and linked_at is null",
        Timestamp.from(claimedAt.minus(CLAIM_TIMEOUT).plus(RETRY_AFTER)),
        personalCode,
        Timestamp.from(claimedAt));
  }

  /** The account's next request moves the cases again. */
  void reopen(String personalCode) {
    jdbcTemplate.update(
        "update account_link set linked_at = null, linking_started_at = null"
            + " where personal_code = ?",
        personalCode);
  }
}
