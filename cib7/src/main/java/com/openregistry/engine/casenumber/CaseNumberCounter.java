package com.openregistry.engine.casenumber;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.springframework.stereotype.Component;

/**
 * Hands out the next case number counter value per process definition key from the engine
 * database's {@code case_number_counter} table ({@code V2__CaseNumberCounter}).
 *
 * <p>Each call runs in its own short transaction on its own connection, not in the engine's: the
 * row lock on the counter is held only for the increment, so parallel starts of one process
 * serialise on the counter for a moment instead of for their whole start transaction. The price is
 * a gap when a start fails after taking its number; case numbers are unique and increasing, not
 * gapless (documented in docs/service-files.md).
 *
 * <p>Portable SQL only (an update, else an insert), so H2 in the tests and Postgres in compose run
 * the same statements. A concurrent first insert for a new key loses on the primary key and retries
 * as an update.
 */
@Component
public class CaseNumberCounter {

  private static final int ATTEMPTS = 5;

  private final DataSource dataSource;

  public CaseNumberCounter(DataSource dataSource) {
    this.dataSource = dataSource;
  }

  /** The next value for {@code processKey}: 1 for the first case. */
  public long next(String processKey) {
    SQLException last = null;
    for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
      try (Connection connection = dataSource.getConnection()) {
        boolean autoCommit = connection.getAutoCommit();
        connection.setAutoCommit(false);
        try {
          long value = increment(connection, processKey);
          connection.commit();
          return value;
        } catch (SQLException e) {
          connection.rollback();
          last = e;
          if (!isDuplicateKey(e)) {
            throw new IllegalStateException("Case number counter failed for " + processKey, e);
          }
        } finally {
          connection.setAutoCommit(autoCommit);
        }
      } catch (SQLException e) {
        throw new IllegalStateException("Case number counter failed for " + processKey, e);
      }
    }
    throw new IllegalStateException("Case number counter kept colliding for " + processKey, last);
  }

  private static long increment(Connection connection, String processKey) throws SQLException {
    int updated;
    try (PreparedStatement update =
        connection.prepareStatement(
            "update case_number_counter set last_value = last_value + 1 where process_key = ?")) {
      update.setString(1, processKey);
      updated = update.executeUpdate();
    }
    if (updated == 0) {
      try (PreparedStatement insert =
          connection.prepareStatement(
              "insert into case_number_counter (process_key, last_value) values (?, 1)")) {
        insert.setString(1, processKey);
        insert.executeUpdate();
      }
    }
    try (PreparedStatement select =
        connection.prepareStatement(
            "select last_value from case_number_counter where process_key = ?")) {
      select.setString(1, processKey);
      try (ResultSet rs = select.executeQuery()) {
        rs.next();
        return rs.getLong(1);
      }
    }
  }

  /** SQLState class 23 is an integrity constraint violation (the primary key here). */
  private static boolean isDuplicateKey(SQLException e) {
    return e.getSQLState() != null && e.getSQLState().startsWith("23");
  }
}
