package com.openregistry.engine.pack;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Proves that the check of a document request refuses what the document service would refuse. */
@Tag("pack")
class DocumentRequestsTest {

  private static ObjectNode request() throws IOException {
    return (ObjectNode)
        new ObjectMapper()
            .readTree(
                """
                {"template": "business-fee-invoice", "owner": {"type": "case", "id": "c1"},
                 "language": "es",
                 "data": {"founder": {"fullName": "Frida Asutaja"},
                          "company": {"name": "Näidis OÜ", "shareCapital": 2500},
                          "stateFee": 265}}""");
  }

  private static void refused(JsonNode request, String reason) throws IOException {
    assertThat(DocumentRequests.problems("spec", request))
        .singleElement()
        .asString()
        .contains("spec", reason);
  }

  @Test
  void aCompleteRequestPasses() throws IOException {
    assertThat(DocumentRequests.problems("spec", request())).isEmpty();
  }

  @Test
  void aWrongTemplateOwnerOrLanguageIsRefused() throws IOException {
    refused(request().put("template", "no-such"), "no template 'no-such'");
    refused(request().put("template", "../documents"), "no template");
    refused(request().put("language", "fr"), "not made in");
    ObjectNode person = request();
    ((ObjectNode) person.path("owner")).put("type", "person");
    refused(person, "owner type");
  }

  @Test
  void dataOutsideTheSchemaIsRefused() throws IOException {
    ObjectNode text = request();
    ((ObjectNode) text.path("data")).put("stateFee", "265");
    refused(text, "/stateFee");
    ObjectNode missing = request();
    ((ObjectNode) missing.path("data")).remove("company");
    refused(missing, "company");
    ObjectNode unknown = request();
    ((ObjectNode) unknown.path("data")).put("html", "<b>");
    refused(unknown, "html");
  }
}
