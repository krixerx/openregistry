package com.openregistry.documents.rendering;

import com.openregistry.documents.storage.StorageKeys;
import java.io.IOException;
import java.io.InputStream;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The portal's name and logo from {@code branding/}, as the PDFs show them. */
@Component
public class Brand {

  private static final Logger LOG = LoggerFactory.getLogger(Brand.class);
  private static final Pattern IMAGE = Pattern.compile("[a-z0-9][a-z0-9-]{0,62}\\.(svg|png|webp)");
  private static final String DEFAULT_NAME = "OpenRegistry";

  private final String root;
  private final JsonMapper jsonMapper;
  private final Logo logo;

  public Brand(@Value("${app.branding:branding}") String root, JsonMapper jsonMapper) {
    this.root = root;
    this.jsonMapper = jsonMapper;
    this.logo = readLogo();
  }

  /** A language without a name of its own gets the English one. */
  public String name(String language) {
    if (!StorageKeys.isSegment(language)) {
      return DEFAULT_NAME;
    }
    String name = read("locales/" + language + "/brand.json").path("name").asString("");
    if (!name.isBlank()) {
      return name;
    }
    return "en".equals(language) ? DEFAULT_NAME : name("en");
  }

  /** Null when the branding has none. */
  public Logo logo() {
    return logo;
  }

  private Logo readLogo() {
    String file = read("brand.json").path("logo").path("light").asString("");
    if (!IMAGE.matcher(file).matches()) {
      LOG.warn("branding/brand.json names no usable logo.light; the PDFs have no logo");
      return null;
    }
    try (InputStream in = new ClassPathResource(root + "/" + file).getInputStream()) {
      return new Logo(file.substring(file.lastIndexOf('.') + 1), in.readAllBytes());
    } catch (IOException e) {
      LOG.warn("branding/{} is not readable; the PDFs have no logo", file, e);
      return null;
    }
  }

  private JsonNode read(String path) {
    ClassPathResource resource = new ClassPathResource(root + "/" + path);
    if (!resource.exists()) {
      return jsonMapper.createObjectNode();
    }
    try (InputStream in = resource.getInputStream()) {
      return jsonMapper.readTree(in);
    } catch (IOException e) {
      throw new IllegalStateException("branding/" + path + " is not readable", e);
    }
  }

  /** An image under its Typst format name. */
  public record Logo(String format, byte[] content) {}
}
