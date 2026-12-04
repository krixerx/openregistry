package com.openregistry.backend.registry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.openregistry.backend.registry.RegistryDescriptor.Operation;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/** The closed set a registry descriptor must stay inside; anything else stops startup. */
class RegistryCatalogTest {

  private static final String VALID =
      """
      platform: 3
      entity: vehicles
      table: reg_vehicles
      key: vin
      fields:
        vin: { type: string }
        year: { type: integer }
        fuelType: { type: string }
      derived:
        ageYears: { yearsSince: year }
      operations:
        lookup: { access: public }
      """;

  /** Every registry descriptor of the pack parses; load() refuses the first one that does not. */
  @Tag("pack")
  @Test
  void everyRegistryDescriptorOfThePackLoads() throws Exception {
    for (Map.Entry<String, RegistryDescriptor> e :
        RegistryCatalog.load("classpath*:registry/*.yaml").entrySet()) {
      assertEquals(e.getKey(), e.getValue().entity(), "entity of " + e.getKey());
    }
  }

  @Test
  void validDescriptorParses() {
    RegistryDescriptor d = RegistryCatalog.parse(yaml(VALID));
    assertEquals("vin", d.sort());
    assertEquals("year", d.derived().get(0).yearsSinceField());
    assertTrue(d.access(Operation.LIST).isEmpty());
  }

  @Test
  void identifiersThatCouldBreakSqlOrPathsAreRefused() {
    assertRefused(VALID.replace("table: reg_vehicles", "table: reg_x\"; drop table documents; --"));
    assertRefused(VALID.replace("table: reg_vehicles", "table: documents"));
    assertRefused(VALID.replace("entity: vehicles", "entity: ../internal"));
    assertRefused(
        VALID.replace("fuelType: { type: string }", "\"fuel\\\"Type\": { type: string }"));
  }

  @Test
  void anythingOutsideTheClosedSetIsRefused() {
    assertRefused(VALID.replace("access: public", "access: everyone"));
    assertRefused(VALID.replace("lookup: { access: public }", "delete: { access: public }"));
    assertRefused(VALID.replace("year: { type: integer }", "year: { type: blob }"));
    assertRefused(VALID.replace("{ yearsSince: year }", "{ yearsSince: vin }"));
    assertRefused(VALID.replace("{ yearsSince: year }", "{ sql: \"now()\" }"));
    assertRefused(VALID.replace("key: vin", "key: owner"));
    assertRefused(VALID.replace("platform: 3", "platform: 4"));
  }

  @Test
  void writeOperationsAreInternalOnlyAndClosed() {
    String writable =
        VALID.replace(
            "lookup: { access: public }",
            "lookup: { access: internal }\n  upsert: { access: internal }\n"
                + "  increment: { access: internal, field: year }");
    RegistryDescriptor d = RegistryCatalog.parse(yaml(writable));
    assertEquals("year", d.incrementField());
    assertTrue(d.access(Operation.UPSERT).isPresent());
    assertRefused(writable.replace("upsert: { access: internal }", "upsert: { access: public }"));
    assertRefused(
        writable.replace("increment: { access: internal,", "increment: { access: public,"));
    assertRefused(writable.replace("field: year", "field: fuelType"));
    assertRefused(writable.replace("field: year", "field: vin"));
    assertRefused(writable.replace("field: year", "field: nope"));
    assertRefused(writable.replace(", field: year", ""));
    assertRefused(
        writable.replace("upsert: { access: internal }", "upsert: { access: internal, sql: x }"));
    assertRefused(VALID.replace("lookup: { access: public }", "delete: { access: internal }"));
  }

  @Test
  void fieldKeysAreClosedAndMaxLengthIsForStrings() {
    assertEquals(
        10,
        RegistryCatalog.parse(
                yaml(
                    VALID.replace("vin: { type: string }", "vin: { type: string, maxLength: 10 }")))
            .field("vin")
            .maxLength());
    assertRefused(
        VALID.replace("year: { type: integer }", "year: { type: integer, maxLength: 4 }"));
    assertRefused(VALID.replace("vin: { type: string }", "vin: { type: string, maxLength: 0 }"));
    assertRefused(VALID.replace("vin: { type: string }", "vin: { type: string, default: x }"));
  }

  private static void assertRefused(String descriptor) {
    assertThrows(
        IllegalArgumentException.class, () -> RegistryCatalog.parse(yaml(descriptor)), descriptor);
  }

  private static Object yaml(String text) {
    return new Yaml(new SafeConstructor(new LoaderOptions())).load(text);
  }
}
