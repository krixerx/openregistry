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

/**
 * The realm is two files: the realm ({@code keycloak/openregistry-realm.json}: settings, roles,
 * groups, clients, their service accounts) and the seeded users ({@code
 * keycloak/openregistry-users-0.json}). Keycloak imports both once, when the realm is first created
 * on an empty database; after that the {@code keycloak-config} one-shot applies the realm file on
 * every start and never reads the users file. Both readers resolve the realm file's {@code ${VAR}}
 * placeholders from their environment. Seeded users may only join the core groups: those are the
 * only ones {@code AuthorizationBootstrap} gives engine grants, so another group would let nobody
 * reach a task. The pull-only deploy bundle carries copies of the realm file and the theme, which
 * must stay identical to their sources.
 */
class RealmFilesTest {

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final Path CORE_REALM = Path.of("../keycloak/openregistry-realm.json");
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
  private static final List<Path> COMPOSE_FILES =
      List.of(Path.of("../docker-compose.yml"), Path.of("../deploy/docker-compose.yml"));
  private static final Path PROD_OVERLAY = Path.of("../docker-compose.prod.yml");
  // Compose's own merge tags in an overlay; a safe YAML parser rejects unknown tags.
  private static final Pattern COMPOSE_MERGE_TAG = Pattern.compile(" !(override|reset)\\b");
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
   * The pull-only deploy bundle carries copies of the core's realm and login theme; a stale copy
   * silently ships an old realm. (Its users file and branding are the deployed pack's.)
   */
  @Test
  void theDeployBundleCopiesMatchTheirSources() throws IOException {
    assertEquals(
        read(CORE_REALM),
        read(Path.of("../deploy/keycloak/openregistry-realm.json")),
        "realm copy");
    assertSameTree(Path.of("../keycloak/themes"), Path.of("../deploy/keycloak/themes"));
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
                  "../keycloak/themes/openregistry/login/messages/messages_"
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
    for (Path compose : COMPOSE_FILES) {
      for (String service : List.of("keycloak", "keycloak-config")) {
        Set<?> passed = environment(compose, service).keySet();
        for (String name : placeholders) {
          assertTrue(
              passed.contains(name),
              compose + ": " + service + " is not passed ${" + name + "} of the realm file");
        }
      }
    }
  }

  /**
   * An overlay that gives Keycloak other values for the realm's placeholders must give the realm
   * sync the same ones, or the sync puts the base file's dev defaults back on every start.
   */
  @Test
  void theProdOverlayGivesTheRealmSyncKeycloaksValues() throws IOException {
    Map<?, ?> keycloak = environment(PROD_OVERLAY, "keycloak");
    Map<?, ?> sync = environment(PROD_OVERLAY, "keycloak-config");
    Matcher m = PLACEHOLDER.matcher(Files.readString(CORE_REALM));
    while (m.find()) {
      String name = m.group(1);
      if (keycloak.containsKey(name)) {
        assertEquals(
            keycloak.get(name), sync.get(name), PROD_OVERLAY + ": keycloak-config " + name);
      }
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
    for (Path compose : COMPOSE_FILES) {
      assertEquals(
          major(KEYCLOAK_IMAGE, image(compose, "keycloak")),
          major(CONFIG_CLI_IMAGE, image(compose, "keycloak-config")),
          compose + ": the keycloak-config tag's Keycloak major differs from the keycloak image's");
    }
  }

  static String major(Pattern pattern, String image) {
    Matcher m = pattern.matcher(image);
    assertTrue(m.matches(), image + " does not match " + pattern);
    return m.group(1);
  }

  private static Map<?, ?> service(Path compose, String name) throws IOException {
    Map<?, ?> file =
        new Yaml(new SafeConstructor(new LoaderOptions()))
            .load(COMPOSE_MERGE_TAG.matcher(Files.readString(compose)).replaceAll(""));
    Object service = ((Map<?, ?>) file.get("services")).get(name);
    assertTrue(service instanceof Map, compose + " has no service " + name);
    return (Map<?, ?>) service;
  }

  private static String image(Path compose, String name) throws IOException {
    return String.valueOf(service(compose, name).get("image"));
  }

  private static Map<?, ?> environment(Path compose, String name) throws IOException {
    Object env = service(compose, name).get("environment");
    assertTrue(env instanceof Map, compose + ": " + name + " has no environment map");
    return (Map<?, ?>) env;
  }

  /** Same files with the same content; line endings may differ (Git's autocrlf). */
  private static void assertSameTree(Path source, Path copy) throws IOException {
    java.util.Map<String, String> a = tree(source);
    java.util.Map<String, String> b = tree(copy);
    assertEquals(a.keySet(), b.keySet(), copy + " lists other files than " + source);
    a.forEach((name, content) -> assertEquals(content, b.get(name), copy + "/" + name));
  }

  private static java.util.Map<String, String> tree(Path root) throws IOException {
    java.util.Map<String, String> files = new java.util.TreeMap<>();
    try (java.util.stream.Stream<Path> walk = java.nio.file.Files.walk(root)) {
      for (Path file : walk.filter(java.nio.file.Files::isRegularFile).toList()) {
        String name = root.relativize(file).toString().replace(java.io.File.separatorChar, '/');
        byte[] bytes = java.nio.file.Files.readAllBytes(file);
        String text = new String(bytes, java.nio.charset.StandardCharsets.ISO_8859_1);
        files.put(name, text.replace("\r\n", "\n"));
      }
    }
    return files;
  }
}
