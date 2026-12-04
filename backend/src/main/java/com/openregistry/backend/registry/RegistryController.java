package com.openregistry.backend.registry;

import com.openregistry.backend.registry.RegistryDescriptor.Access;
import com.openregistry.backend.registry.RegistryDescriptor.Derived;
import com.openregistry.backend.registry.RegistryDescriptor.Field;
import com.openregistry.backend.registry.RegistryDescriptor.Operation;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Year;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

/**
 * Serves every registry entity a service pack declares, under the endpoint class its descriptor
 * names (docs/security.md rule 5): {@code /api/public/registry/<entity>[/<key>]} for harmless
 * reference data, {@code /api/internal/registry/<entity>[/<key>]} for the engine, called directly.
 *
 * <p>An entity, or an operation of it, that the descriptor does not offer on the requested class is
 * a 404, the same answer as an unknown entity, so the public path reveals nothing about internal
 * registries. Identifiers in the SQL come from the checked descriptor and are always quoted; the
 * key is always a bound parameter. A list returns at most {@link #LIST_LIMIT} rows.
 *
 * <p>Writes (platform API 3.2) exist only on the internal class: {@code PUT
 * /api/internal/registry/<entity>/<key>} inserts or updates one row from a strict typed body (only
 * declared fields, each of its type and within its {@code maxLength}; the key comes from the path),
 * and {@code POST /api/internal/registry/<entity>/<key>/increment} adds {@code by} to the
 * descriptor's increment field and returns the row, in one statement, so two cases never get the
 * same number. Both answer with the stored row; a body that breaks a rule is a 400 naming it.
 */
@RestController
public class RegistryController {

  static final int LIST_LIMIT = 1000;

  private final RegistryCatalog catalog;
  private final RegistryMigrations migrations;
  private final NamedParameterJdbcTemplate jdbc;

  /** Largest step an increment may take. */
  static final int MAX_INCREMENT = 1000;

  private static final int UPSERT_ATTEMPTS = 3;

  private final TransactionTemplate transactions;

  public RegistryController(
      RegistryCatalog catalog,
      RegistryMigrations migrations,
      NamedParameterJdbcTemplate jdbc,
      PlatformTransactionManager transactionManager) {
    this.catalog = catalog;
    this.migrations = migrations;
    this.jdbc = jdbc;
    this.transactions = new TransactionTemplate(transactionManager);
  }

  @PutMapping("/api/internal/registry/{entity}/{key}")
  public Map<String, Object> internalUpsert(
      @PathVariable String entity, @PathVariable String key, @RequestBody JsonNode body) {
    RegistryDescriptor d = served(entity, Operation.UPSERT, Access.INTERNAL);
    Field keyField = d.field(d.key());
    Object keyValue = writableKey(d, key);
    Map<String, Object> values = typedBody(d, body);
    if (values.containsKey(keyField.name())) {
      if (!keyValue.equals(values.get(keyField.name()))) {
        throw badRequest("'" + keyField.name() + "' in the body differs from the key in the path");
      }
      values.remove(keyField.name());
    }
    MapSqlParameterSource params = new MapSqlParameterSource("key", keyValue);
    values.forEach(params::addValue);
    for (int attempt = 1; ; attempt++) {
      try {
        transactions.executeWithoutResult(status -> upsert(d, values, params));
        return lookup(d, keyValue);
      } catch (DuplicateKeyException e) {
        // A parallel insert of the same key won; the next attempt updates its row.
        if (attempt == UPSERT_ATTEMPTS) {
          throw e;
        }
      } catch (DataIntegrityViolationException e) {
        throw badRequest("the row breaks a rule of the registry (a required field is missing?)");
      }
    }
  }

  @PostMapping("/api/internal/registry/{entity}/{key}/increment")
  public Map<String, Object> internalIncrement(
      @PathVariable String entity, @PathVariable String key, @RequestBody JsonNode body) {
    RegistryDescriptor d = served(entity, Operation.INCREMENT, Access.INTERNAL);
    Object keyValue = writableKey(d, key);
    if (body == null || !body.isObject() || body.size() != 1 || !body.has("by")) {
      throw badRequest("the body must be exactly {\"by\": <integer>}");
    }
    JsonNode by = body.get("by");
    if (!by.isIntegralNumber()
        || !by.canConvertToInt()
        || by.asInt() < 1
        || by.asInt() > MAX_INCREMENT) {
      throw badRequest("'by' must be an integer from 1 to " + MAX_INCREMENT);
    }
    String column = quote(d.field(d.incrementField()).column());
    String sql =
        "update "
            + table(d)
            + " set "
            + column
            + " = coalesce("
            + column
            + ", 0) + :by where "
            + quote(d.field(d.key()).column())
            + " = :key";
    // One update statement: the row lock makes parallel increments queue, and the select in the
    // same transaction reads this transaction's own value.
    return transactions.execute(
        status -> {
          int updated =
              jdbc.update(
                  sql, new MapSqlParameterSource("key", keyValue).addValue("by", by.asInt()));
          if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
          }
          return lookup(d, keyValue);
        });
  }

  private void upsert(
      RegistryDescriptor d, Map<String, Object> values, MapSqlParameterSource params) {
    String keyColumn = quote(d.field(d.key()).column());
    if (!values.isEmpty()) {
      String assignments =
          values.keySet().stream()
              .map(name -> quote(d.field(name).column()) + " = :" + name)
              .collect(Collectors.joining(", "));
      int updated =
          jdbc.update(
              "update " + table(d) + " set " + assignments + " where " + keyColumn + " = :key",
              params);
      if (updated > 0) {
        return;
      }
    } else {
      Integer present =
          jdbc.queryForObject(
              "select count(*) from " + table(d) + " where " + keyColumn + " = :key",
              params,
              Integer.class);
      if (present != null && present > 0) {
        return;
      }
    }
    StringBuilder columns = new StringBuilder(keyColumn);
    StringBuilder placeholders = new StringBuilder(":key");
    for (String name : values.keySet()) {
      columns.append(", ").append(quote(d.field(name).column()));
      placeholders.append(", :").append(name);
    }
    jdbc.update(
        "insert into " + table(d) + " (" + columns + ") values (" + placeholders + ")", params);
  }

  /**
   * The body as field name to typed value: only declared fields, each of its type; a string within
   * its {@code maxLength}; {@code null} allowed (a required column then refuses it).
   */
  private static Map<String, Object> typedBody(RegistryDescriptor d, JsonNode body) {
    if (body == null || !body.isObject()) {
      throw badRequest("the body must be a JSON object of the registry's fields");
    }
    Map<String, Object> values = new LinkedHashMap<>();
    for (Map.Entry<String, JsonNode> entry : body.properties()) {
      Field field =
          d.fields().stream()
              .filter(f -> f.name().equals(entry.getKey()))
              .findFirst()
              .orElseThrow(() -> badRequest("unknown field '" + entry.getKey() + "'"));
      values.put(field.name(), typed(field, entry.getValue()));
    }
    return values;
  }

  private static Object typed(Field field, JsonNode value) {
    if (value.isNull()) {
      return null;
    }
    String wrong = "'" + field.name() + "' must be " + field.type().name().toLowerCase();
    switch (field.type()) {
      case STRING -> {
        if (!value.isTextual()) {
          throw badRequest(wrong);
        }
        String text = value.asText();
        if (field.maxLength() != null
            && text.codePointCount(0, text.length()) > field.maxLength()) {
          throw badRequest(
              "'" + field.name() + "' is longer than " + field.maxLength() + " characters");
        }
        return text;
      }
      case INTEGER -> {
        if (!value.isIntegralNumber() || !value.canConvertToInt()) {
          throw badRequest(wrong);
        }
        return value.asInt();
      }
      case NUMBER -> {
        if (!value.isNumber()) {
          throw badRequest(wrong);
        }
        return value.asDouble();
      }
      case BOOLEAN -> {
        if (!value.isBoolean()) {
          throw badRequest(wrong);
        }
        return value.asBoolean();
      }
    }
    throw badRequest(wrong);
  }

  /** The path key typed for a write: a key that cannot be stored is a 400, not a lookup miss. */
  private static Object writableKey(RegistryDescriptor d, String key) {
    Field field = d.field(d.key());
    if (field.type() == RegistryDescriptor.Type.STRING) {
      if (field.maxLength() != null && key.codePointCount(0, key.length()) > field.maxLength()) {
        throw badRequest(
            "'" + field.name() + "' is longer than " + field.maxLength() + " characters");
      }
      return key;
    }
    return keyValue(d, key);
  }

  private String table(RegistryDescriptor d) {
    return quote(migrations.schema()) + "." + quote(d.table());
  }

  private static ResponseStatusException badRequest(String reason) {
    return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
  }

  @GetMapping("/api/public/registry/{entity}")
  public List<Map<String, Object>> publicList(@PathVariable String entity) {
    return list(served(entity, Operation.LIST, Access.PUBLIC));
  }

  @GetMapping("/api/public/registry/{entity}/{key}")
  public Map<String, Object> publicLookup(@PathVariable String entity, @PathVariable String key) {
    return lookup(served(entity, Operation.LOOKUP, Access.PUBLIC), key);
  }

  @GetMapping("/api/internal/registry/{entity}")
  public List<Map<String, Object>> internalList(@PathVariable String entity) {
    return list(served(entity, Operation.LIST, Access.INTERNAL));
  }

  @GetMapping("/api/internal/registry/{entity}/{key}")
  public Map<String, Object> internalLookup(@PathVariable String entity, @PathVariable String key) {
    return lookup(served(entity, Operation.LOOKUP, Access.INTERNAL), key);
  }

  /**
   * One row of an entity that offers {@code lookup} (on either class), for a form lookup ({@link
   * LookupController}); empty when the entity, the operation or the row is missing.
   */
  Optional<Map<String, Object>> find(String entity, String key) {
    Optional<RegistryDescriptor> d =
        catalog.entity(entity).filter(r -> r.access(Operation.LOOKUP).isPresent());
    if (d.isEmpty()) {
      return Optional.empty();
    }
    try {
      return Optional.of(lookup(d.get(), key));
    } catch (ResponseStatusException e) {
      return Optional.empty();
    }
  }

  private RegistryDescriptor served(String entity, Operation operation, Access access) {
    return catalog
        .entity(entity)
        .filter(d -> d.access(operation).filter(access::equals).isPresent())
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
  }

  private List<Map<String, Object>> list(RegistryDescriptor d) {
    String sql =
        select(d)
            + " order by "
            + quote(d.field(d.sort()).column())
            + ", "
            + quote(d.field(d.key()).column())
            + " limit "
            + LIST_LIMIT;
    return jdbc.query(sql, Map.of(), (rs, row) -> toJson(d, rs));
  }

  private Map<String, Object> lookup(RegistryDescriptor d, String key) {
    return lookup(d, keyValue(d, key));
  }

  private Map<String, Object> lookup(RegistryDescriptor d, Object keyValue) {
    String sql = select(d) + " where " + quote(d.field(d.key()).column()) + " = :key";
    List<Map<String, Object>> rows =
        jdbc.query(sql, new MapSqlParameterSource("key", keyValue), (rs, row) -> toJson(d, rs));
    if (rows.isEmpty()) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    }
    return rows.get(0);
  }

  private String select(RegistryDescriptor d) {
    String columns =
        d.fields().stream().map(f -> quote(f.column())).collect(Collectors.joining(", "));
    return "select " + columns + " from " + quote(migrations.schema()) + "." + quote(d.table());
  }

  /** The key converted to its field's type; a key that cannot be one matches no row. */
  private static Object keyValue(RegistryDescriptor d, String key) {
    Field field = d.field(d.key());
    try {
      return switch (field.type()) {
        case STRING -> key;
        case INTEGER -> Integer.valueOf(key);
        case NUMBER -> Double.valueOf(key);
        case BOOLEAN -> Boolean.valueOf(key);
      };
    } catch (NumberFormatException e) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    }
  }

  private static Map<String, Object> toJson(RegistryDescriptor d, ResultSet rs)
      throws SQLException {
    Map<String, Object> out = new LinkedHashMap<>();
    for (Field field : d.fields()) {
      Object value =
          switch (field.type()) {
            case STRING -> rs.getString(field.column());
            case INTEGER -> rs.getInt(field.column());
            case NUMBER -> rs.getDouble(field.column());
            case BOOLEAN -> rs.getBoolean(field.column());
          };
      out.put(field.name(), rs.wasNull() ? null : value);
    }
    int currentYear = Year.now().getValue();
    for (Derived derived : d.derived()) {
      Object year = out.get(derived.yearsSinceField());
      out.put(derived.name(), year instanceof Integer y ? Math.max(0, currentYear - y) : null);
    }
    return out;
  }

  private static String quote(String identifier) {
    return "\"" + identifier + "\"";
  }
}
