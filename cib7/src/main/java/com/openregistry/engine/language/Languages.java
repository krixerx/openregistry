package com.openregistry.engine.language;

import java.io.IOException;
import java.io.InputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.core.io.ClassPathResource;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * The languages the services are offered in, the first being the default. Read from the file,
 * because the parse listener and tests need them outside Spring.
 */
public record Languages(List<String> all) {

  public static final List<String> SUPPORTED = List.of("en", "ar", "es");

  private static final String KEY = "openregistry.languages";

  public Languages {
    if (all == null || all.isEmpty()) {
      throw new IllegalArgumentException(KEY + " must list at least one language");
    }
    Set<String> seen = new HashSet<>();
    for (String language : all) {
      if (!SUPPORTED.contains(language)) {
        throw new IllegalArgumentException(
            KEY
                + " has '"
                + language
                + "', which the platform has no texts for; supported: "
                + String.join(", ", SUPPORTED));
      }
      if (!seen.add(language)) {
        throw new IllegalArgumentException(KEY + " lists '" + language + "' more than once");
      }
    }
    if (!seen.contains("en")) {
      throw new IllegalArgumentException(KEY + " must include en, was " + all);
    }
    all = List.copyOf(all);
  }

  public static Languages configured() {
    ClassPathResource resource = new ClassPathResource("application.yaml");
    try (InputStream in = resource.getInputStream()) {
      return new Languages(fromYaml(in));
    } catch (IOException e) {
      throw new IllegalStateException("application.yaml is not readable", e);
    }
  }

  /** Reads the first document of the file, the one without a profile. */
  public static List<String> fromYaml(InputStream yaml) {
    Object first =
        new Yaml(new SafeConstructor(new LoaderOptions())).loadAll(yaml).iterator().next();
    if (first instanceof Map<?, ?> root
        && root.get("openregistry") instanceof Map<?, ?> openregistry
        && openregistry.get("languages") instanceof List<?> list
        && list.stream().allMatch(String.class::isInstance)) {
      return list.stream().map(String.class::cast).toList();
    }
    throw new IllegalArgumentException(KEY + " must be a list of language codes");
  }

  public String defaultLanguage() {
    return all.get(0);
  }
}
