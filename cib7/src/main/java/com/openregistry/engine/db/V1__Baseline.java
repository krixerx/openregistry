package com.openregistry.engine.db;

import java.sql.Connection;
import java.sql.Statement;
import java.util.List;
import java.util.Locale;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.stereotype.Component;

/**
 * The engine database's whole schema: CIB seven's {@code ACT_*} tables from the create scripts the
 * engine jar ships, and the {@code case_number_counter} table behind {@code CaseNumberCounter}.
 *
 * <p>Why not {@code camunda.bpm.database.schema-update: true}: it only creates missing tables and
 * never applies the jar's {@code db/upgrade} scripts, so after a CIB seven upgrade on a persistent
 * database the engine would refuse to start on a version mismatch. With Flyway, an engine upgrade
 * ships as the next migration that runs the matching {@code <db>_engine_<from>_to_<to>.sql} and
 * {@code <db>_extensions_<from>_to_<to>.sql} from the new jar, and the engine itself only checks
 * the version ({@code schema-update: false}).
 *
 * <p>The component order is the engine's own ({@code AbstractPersistenceSession#dbSchemaUpdate}).
 * The {@code extensions} tables belong to the webclient, which 3.0 leaves off by default ({@code
 * webclientExtensionsEnabled}); they are created anyway so switching it on needs no migration. The
 * database type picks the script variant, so tests on H2 run the same migration as Postgres.
 */
@Component
public class V1__Baseline extends BaseJavaMigration {

  private static final List<String> COMPONENTS =
      List.of(
          "engine",
          "history",
          "identity",
          "case.engine",
          "case.history",
          "decision.engine",
          "decision.history",
          "extensions");

  @Override
  public void migrate(Context context) throws Exception {
    Connection connection = context.getConnection();
    String db = databaseType(connection.getMetaData().getDatabaseProductName());
    for (String component : COMPONENTS) {
      ScriptUtils.executeSqlScript(
          connection,
          new ClassPathResource(
              "org/cibseven/bpm/engine/db/create/activiti."
                  + db
                  + ".create."
                  + component
                  + ".sql"));
    }
    try (Statement statement = connection.createStatement()) {
      statement.execute(
          "create table case_number_counter ("
              + " process_key varchar(255) not null primary key,"
              + " last_value bigint not null)");
    }
  }

  /** CIB seven's script name for a JDBC product name. */
  static String databaseType(String productName) {
    String name = productName.toLowerCase(Locale.ROOT);
    if (name.contains("postgres")) {
      return "postgres";
    }
    if (name.equals("h2")) {
      return "h2";
    }
    throw new IllegalStateException("No CIB seven schema scripts wired for " + productName);
  }
}
