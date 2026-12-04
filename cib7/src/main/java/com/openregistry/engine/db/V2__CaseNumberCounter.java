package com.openregistry.engine.db;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.springframework.stereotype.Component;

/**
 * The counter behind engine-minted case numbers (platform API 3.2, {@code CaseNumberCounter}): one
 * row per process definition key. Additive, and plain SQL that H2 and Postgres both accept.
 */
@Component
public class V2__CaseNumberCounter extends BaseJavaMigration {

  @Override
  public void migrate(Context context) throws Exception {
    try (Statement statement = context.getConnection().createStatement()) {
      statement.execute(
          "create table case_number_counter ("
              + " process_key varchar(255) not null primary key,"
              + " last_value bigint not null)");
    }
  }
}
