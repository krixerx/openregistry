package com.openregistry.documents.records;

import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * The document categories and who may create each. Only the system makes a {@code generated-} one,
 * so nobody can pass off their own PDF as issued (docs/security.md rule 6).
 */
@Component
public class DocumentCategories {

  private static final Logger LOG = LoggerFactory.getLogger(DocumentCategories.class);

  /** The certificate a case issues. */
  public static final String CERTIFICATE = "generated-certificate";

  static final String SYSTEM_PREFIX = "generated-";
  private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9-]{0,62}");

  static final int PLATFORM = 3;

  private static final Set<String> ROOT_KEYS = Set.of("$comment", "platform", "categories");

  public enum By {
    APPLICANT,
    SYSTEM
  }

  private final Map<String, By> categories;

  public DocumentCategories(
      @Value("${app.documents.categories:classpath*:documents.json}") String location)
      throws IOException {
    this.categories = load(location);
    LOG.info("Document categories: {}", categories);
  }

  public boolean isApplicantUpload(String category) {
    return categories.get(category) == By.APPLICANT;
  }

  public boolean isSystem(String category) {
    return categories.get(category) == By.SYSTEM;
  }

  public Map<String, By> all() {
    return categories;
  }

  static Map<String, By> load(String location) throws IOException {
    Map<String, By> loaded = new LinkedHashMap<>();
    loaded.put(CERTIFICATE, By.SYSTEM);
    Resource[] resources = new PathMatchingResourcePatternResolver().getResources(location);
    if (resources.length > 1) {
      throw new IllegalStateException("More than one documents.json on the classpath");
    }
    for (Resource resource : resources) {
      try (InputStream in = resource.getInputStream()) {
        parse(new Yaml(new SafeConstructor(new LoaderOptions())).load(in)).forEach(loaded::put);
      } catch (RuntimeException e) {
        throw new IllegalStateException(resource + " is invalid: " + e.getMessage(), e);
      }
    }
    return Map.copyOf(loaded);
  }

  /** Any unknown key or value is refused. */
  static Map<String, By> parse(Object document) {
    if (!(document instanceof Map<?, ?> root)) {
      throw new IllegalArgumentException("documents.json must be an object");
    }
    for (Object key : root.keySet()) {
      if (!ROOT_KEYS.contains(String.valueOf(key))) {
        throw new IllegalArgumentException("unknown key '" + key + "'");
      }
    }
    if (!(root.get("platform") instanceof Integer p) || p != PLATFORM) {
      throw new IllegalArgumentException("platform must be " + PLATFORM);
    }
    if (!(root.get("categories") instanceof Map<?, ?> categories)) {
      throw new IllegalArgumentException("categories must be an object");
    }
    Map<String, By> parsed = new LinkedHashMap<>();
    for (Map.Entry<?, ?> entry : categories.entrySet()) {
      String name = String.valueOf(entry.getKey());
      if (!NAME.matcher(name).matches()) {
        throw new IllegalArgumentException("category '" + name + "' is not lowercase-kebab");
      }
      if (CERTIFICATE.equals(name)) {
        throw new IllegalArgumentException(CERTIFICATE + " is the core's own category");
      }
      if (!(entry.getValue() instanceof Map<?, ?> spec)
          || spec.size() != 1
          || !(spec.get("by") instanceof String byText)) {
        throw new IllegalArgumentException(
            name + " must be { \"by\": \"applicant\" | \"system\" }");
      }
      By by =
          switch (byText) {
            case "applicant" -> By.APPLICANT;
            case "system" -> By.SYSTEM;
            default -> throw new IllegalArgumentException(name + ".by must be applicant or system");
          };
      if ((by == By.SYSTEM) != name.startsWith(SYSTEM_PREFIX)) {
        throw new IllegalArgumentException(
            name + ": system categories start with '" + SYSTEM_PREFIX + "', applicant ones do not");
      }
      parsed.put(name, by);
    }
    return parsed;
  }
}
