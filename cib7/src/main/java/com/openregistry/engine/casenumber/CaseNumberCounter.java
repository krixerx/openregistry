package com.openregistry.engine.casenumber;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.springframework.stereotype.Component;

/**
 * Hands out case numbers per process, in a short transaction of its own so parallel starts do not
 * wait for each other. A failed start leaves a gap.
 */
@Component
public class CaseNumberCounter {

  private static final int ATTEMPTS = 5;

  private final DataSource dataSource;

  public CaseNumberCounter(DataSource dataSource) {
    this.dataSource = dataSource;
  }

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

  /** SQLState class 23: another start inserted the first row. */
  private static boolean isDuplicateKey(SQLException e) {
    return e.getSQLState() != null && e.getSQLState().startsWith("23");
  }
}
