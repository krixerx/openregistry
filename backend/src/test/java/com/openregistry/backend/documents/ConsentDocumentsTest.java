package com.openregistry.backend.documents;

import static org.assertj.core.api.Assertions.assertThat;

import com.openregistry.backend.RepoPaths;
import java.nio.file.Files;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** The documents a co-signer may open are uploads of an applicant. */
class ConsentDocumentsTest {

  @Tag("pack")
  @Test
  void consentDocumentsAreDeclaredApplicantCategories() throws Exception {
    JsonNode categories =
        new ObjectMapper()
            .readTree(Files.readString(RepoPaths.DOCUMENT_CATEGORIES))
            .path("categories");
    for (var descriptor : ConsentCatalogAccess.descriptors().values()) {
      for (var document : descriptor.documents().values()) {
        assertThat(categories.path(document.category()).path("by").asString(""))
            .as(descriptor.purpose() + ": " + document.category())
            .isEqualTo("applicant");
      }
    }
  }
}
