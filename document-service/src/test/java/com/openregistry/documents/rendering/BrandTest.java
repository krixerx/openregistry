package com.openregistry.documents.rendering;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** The branding the build adds, and the defaults without it. */
class BrandTest {

  @Test
  void thePortalsNameAndLogoAreOnTheClasspath() {
    Brand brand = new Brand("branding", new JsonMapper());
    assertThat(brand.name("es")).isEqualTo("OpenRegistry");
    assertThat(brand.logo().format()).isEqualTo("svg");
    assertThat(brand.logo().content()).isNotEmpty();
  }

  @Test
  void withoutBrandingTheDocumentsStillHaveAName() {
    Brand brand = new Brand("no-branding", new JsonMapper());
    assertThat(brand.name("es")).isEqualTo("OpenRegistry");
    assertThat(brand.logo()).isNull();
  }
}
