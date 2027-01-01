package com.openregistry.engine.documents;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;

/** The portal's name from {@code branding/}, for the emails. */
public final class DocumentBrand {

  private static final Logger log = LoggerFactory.getLogger(DocumentBrand.class);
  private static final ObjectMapper JSON = new ObjectMapper();

  static final String DEFAULT_NAME = "OpenRegistry";

  private final String root;

  DocumentBrand(String root) {
    this.root = root;
  }

  /** A language without a name of its own gets the English one. */
  Map<String, Object> model(String language) {
    String name = name(language);
    if (name == null && !"en".equals(language)) {
      name = name("en");
    }
    return Map.of("name", name == null ? DEFAULT_NAME : name);
  }

  private String name(String language) {
    String path = "locales/" + language + "/brand.json";
    ClassPathResource resource = new ClassPathResource(root + "/" + path);
    if (!resource.exists()) {
      return null;
    }
    try (InputStream in = resource.getInputStream()) {
      JsonNode name = JSON.readTree(in).path("name");
      return name.isTextual() && !name.asText().isBlank() ? name.asText() : null;
    } catch (IOException e) {
      log.warn("branding/{} is not readable JSON; using the default name", path, e);
      return null;
    }
  }
}
