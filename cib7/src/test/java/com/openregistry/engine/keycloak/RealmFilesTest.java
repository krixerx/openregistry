package com.openregistry.engine.keycloak;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openregistry.engine.RepoPaths;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/** Checks the realm file, the seeded users file and how the compose file passes them on. */
class RealmFilesTest {

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final Path CORE_REALM = Path.of("../deploy/keycloak/openregistry-realm.json");
  private static final Path PACK_USERS = RepoPaths.KEYCLOAK_USERS;
  private static final Set<String> CORE_GROUPS =
      Set.of("applicant", "civil-servant", "openregistry-admin");
  private static final String BUSINESS_GROUP = "openregistry-business";
  private static final String BUSINESS_ACCOUNT = "service-account-openregistry-business";
  private static final Set<String> USER_KEYS =
      Set.of(
          "username",
          "enabled",
          "emailVerified",
          "firstName",
          "lastName",
          "email",
          "credentials",
          "groups",
          "attributes");
  private static final Pattern PERSONAL_CODE = Pattern.compile("^[A-Z0-9]{11}$");
  private static final Pattern USERNAME = Pattern.compile("^[a-z0-9][a-z0-9._-]{0,62}$");
  private static final String SERVICE_ACCOUNT = "service-account-";
  private static final Path COMPOSE = Path.of("../deploy/docker-compose.yml");
  private static final Pattern PLACEHOLDER = Pattern.compile("(?<!\\$)\\$\\{([^}]*)}");
  private static final Pattern SMTP_PLACEHOLDER = Pattern.compile("\\$\\{KEYCLOAK_SMTP_[A-Z_]+}");
  static final Pattern KEYCLOAK_IMAGE =
      Pattern.compile("quay\\.io/keycloak/keycloak:(\\d+)\\.\\d+\\.\\d+(-\\d+)?");
  static final Pattern CONFIG_CLI_IMAGE =
      Pattern.compile("adorsys/keycloak-config-cli:\\d+\\.\\d+\\.\\d+-(\\d+)\\.\\d+\\.\\d+");

  private static JsonNode read(Path path) throws IOException {
    return JSON.readTree(path.toFile());
  }

  @Test
  void theCoreRealmHoldsOnlyCoreGroupsAndServiceAccounts() throws IOException {
    JsonNode realm = read(CORE_REALM);
    Set<String> groups = new TreeSet<>();
    realm.path("groups").forEach(g -> groups.add(g.path("name").asText()));
    Set<String> expected = new TreeSet<>(CORE_GROUPS);
    expected.add(BUSINESS_GROUP);
    assertEquals(expected, groups);
    realm
        .path("users")
        .forEach(
            u ->
                assertTrue(
                    u.path("username").asText().startsWith(SERVICE_ACCOUNT),
                    u.path("username").asText() + " belongs in the pack's users file"));
  }

  /** The engine trusts the business group's grants only with the business client's token. */
  @Test
  void onlyTheBackendsAccountIsInTheBusinessGroupAndNoAccountIsAnAdministrator()
      throws IOException {
    JsonNode realm = read(CORE_REALM);
    JsonNode business = null;
    for (JsonNode group : realm.path("groups")) {
      if (group.path("name").asText().equals(BUSINESS_GROUP)) {
        business = group;
      }
    }
    assertNotNull(business);
    assertTrue(business.path("realmRoles").isEmpty(), "the business group carries no realm role");
    for (JsonNode user : realm.path("users")) {
      String name = user.path("username").asText();
      List<String> joined = new ArrayList<>();
      user.path("groups").forEach(g -> joined.add(g.asText()));
      assertEquals(
          name.equals(BUSINESS_ACCOUNT) ? List.of("/" + BUSINESS_GROUP) : List.of(),
          joined,
          name + " groups");
      assertTrue(user.path("realmRoles").isEmpty(), name + " has realm roles");
    }
  }

  @Tag("pack")
  @Test
  void thePacksUsersJoinOnlyCoreGroups() throws IOException {
    // A pack need not seed users; a customer may create them in Keycloak instead.
    assumeTrue(java.nio.file.Files.exists(PACK_USERS), "the pack seeds no users");
    JsonNode file = read(PACK_USERS);
    assertEquals(read(CORE_REALM).path("realm").asText(), file.path("realm").asText());
    Set<String> fileKeys = new HashSet<>();
    file.fieldNames().forEachRemaining(fileKeys::add);
    assertEquals(Set.of("realm", "users"), fileKeys, "the users file holds a realm name and users");
    Set<String> seen = new HashSet<>();
    for (JsonNode user : file.path("users")) {
      String name = user.path("username").asText();
      assertTrue(USERNAME.matcher(name).matches(), "username " + name);
      assertFalse(name.startsWith(SERVICE_ACCOUNT), name + ": service accounts are core");
      assertTrue(seen.add(name), name + " twice");
      user.fieldNames()
          .forEachRemaining(
              key -> assertTrue(USER_KEYS.contains(key), name + ": '" + key + "' is not allowed"));
      for (JsonNode group : user.path("groups")) {
        String path = group.asText();
        assertTrue(
            path.startsWith("/") && CORE_GROUPS.contains(path.substring(1)),
            name + " joins " + path + ", which is not a core group");
      }
      for (JsonNode credential : user.path("credentials")) {
        assertEquals("password", credential.path("type").asText(), name + ": credential type");
      }
      user.path("attributes")
          .properties()
          .forEach(
              attribute -> {
                assertEquals(
                    "personalCode", attribute.getKey(), name + ": only a personal code is seeded");
                assertEquals(1, attribute.getValue().size(), name + ": one personal code");
                assertTrue(
                    PERSONAL_CODE.matcher(attribute.getValue().get(0).asText()).matches(),
                    name + ": personal code " + attribute.getValue());
              });
    }
  }

  /**
   * The login page offers the core's UI languages (one folder each in {@code
   * frontend/src/i18n/locales}), with the theme's shell strings in each.
   */
  @Test
  void theRealmOffersTheCoreLanguagesWithThemeStrings() throws IOException {
    Set<String> core = new TreeSet<>();
    try (java.util.stream.Stream<Path> dirs =
        java.nio.file.Files.list(Path.of("../frontend/src/i18n/locales"))) {
      dirs.filter(java.nio.file.Files::isDirectory)
          .forEach(d -> core.add(d.getFileName().toString()));
    }
    Set<String> realm = new TreeSet<>();
    read(CORE_REALM).path("supportedLocales").forEach(l -> realm.add(l.asText()));
    assertEquals(core, realm, "realm supportedLocales");
    for (String lang : core) {
      assertTrue(
          java.nio.file.Files.isRegularFile(
              Path.of(
                  "../deploy/keycloak/themes/openregistry/login/messages/messages_"
                      + lang
                      + ".properties")),
          "login theme messages_" + lang + ".properties");
    }
  }

  /**
   * An unresolved placeholder becomes the literal value (Keycloak's import) or fails the realm
   * sync, and a Keycloak built-in text such as {@code ${role_offline-access}} would need escaping
   * as {@code $${...}} for the sync. So every placeholder must be a variable that both readers get.
   */
  @Test
  void everyRealmPlaceholderIsPassedToKeycloakAndTheRealmSync() throws IOException {
    Set<String> placeholders = new TreeSet<>();
    Matcher m = PLACEHOLDER.matcher(Files.readString(CORE_REALM));
    while (m.find()) {
      placeholders.add(m.group(1));
    }
    assertFalse(placeholders.isEmpty(), "the realm file has no placeholders");
    for (String service : List.of("keycloak", "keycloak-config")) {
      Set<?> passed = environment(service).keySet();
      for (String name : placeholders) {
        assertTrue(
            passed.contains(name), service + " is not passed ${" + name + "} of the realm file");
      }
    }
  }

  /** With other values the sync would undo what Keycloak imported, on every start. */
  @Test
  void theRealmSyncGetsKeycloaksValues() throws IOException {
    Map<?, ?> keycloak = environment("keycloak");
    Map<?, ?> sync = environment("keycloak-config");
    Matcher m = PLACEHOLDER.matcher(Files.readString(CORE_REALM));
    while (m.find()) {
      String name = m.group(1);
      assertEquals(keycloak.get(name), sync.get(name), "keycloak-config " + name);
    }
    assertEquals(keycloak.get("KC_BOOTSTRAP_ADMIN_USERNAME"), sync.get("KEYCLOAK_USER"));
    assertEquals(keycloak.get("KC_BOOTSTRAP_ADMIN_PASSWORD"), sync.get("KEYCLOAK_PASSWORD"));
  }

  /** Each deployment names its own mail relay and its password in .env, never in git (D8). */
  @Test
  void theRealmsMailServerIsOnlyPlaceholders() throws IOException {
    JsonNode smtp = read(CORE_REALM).path("smtpServer");
    assertTrue(smtp.path("password").asText().startsWith("${"), "smtpServer.password");
    assertEquals(Set.of(), smtpLiterals(smtp));
  }

  @Test
  void aLiteralMailPasswordIsCaught() {
    JsonNode smtp =
        JSON.createObjectNode().put("host", "${KEYCLOAK_SMTP_HOST}").put("password", "s3cret");
    assertEquals(Set.of("password"), smtpLiterals(smtp));
  }

  private static Set<String> smtpLiterals(JsonNode smtp) {
    Set<String> literals = new TreeSet<>();
    smtp.fields()
        .forEachRemaining(
            e -> {
              String value = e.getValue().asText();
              if (!value.isEmpty() && !SMTP_PLACEHOLDER.matcher(value).matches()) {
                literals.add(e.getKey());
              }
            });
    return literals;
  }

  /** keycloak-config-cli talks to the admin API of the Keycloak version its tag names. */
  @Test
  void theRealmSyncIsBuiltForKeycloaksMajorVersion() throws IOException {
    assertEquals(
        major(KEYCLOAK_IMAGE, image("keycloak")),
        major(CONFIG_CLI_IMAGE, image("keycloak-config")),
        "the keycloak-config tag's Keycloak major differs from the keycloak image's");
  }

  static String major(Pattern pattern, String image) {
    Matcher m = pattern.matcher(image);
    assertTrue(m.matches(), image + " does not match " + pattern);
    return m.group(1);
  }

  private static Map<?, ?> service(String name) throws IOException {
    Map<?, ?> file =
        new Yaml(new SafeConstructor(new LoaderOptions())).load(Files.readString(COMPOSE));
    Object service = ((Map<?, ?>) file.get("services")).get(name);
    assertTrue(service instanceof Map, COMPOSE + " has no service " + name);
    return (Map<?, ?>) service;
  }

  private static String image(String name) throws IOException {
    return String.valueOf(service(name).get("image"));
  }

  private static Map<?, ?> environment(String name) throws IOException {
    Object env = service(name).get("environment");
    assertTrue(env instanceof Map, name + " has no environment map");
    return (Map<?, ?>) env;
  }
}
