package com.openregistry.documents;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** One request per document and size, as a caller sends it, with texts the PDF must show. */
public record Examples(String name, ObjectNode request) {

  private static final Path FOLDER = Path.of("src/test/resources/examples");

  public static List<Examples> all() throws IOException {
    JsonMapper jsonMapper = new JsonMapper();
    try (Stream<Path> files = Files.list(FOLDER)) {
      return files
          .sorted()
          .map(
              f ->
                  new Examples(
                      f.getFileName().toString().replace(".json", ""),
                      (ObjectNode) jsonMapper.readTree(f)))
          .toList();
    }
  }

  public String template() {
    return request.get("template").asString();
  }

  public String ownerId() {
    return request.at("/owner/id").asString();
  }

  public ObjectNode data() {
    return (ObjectNode) request.get("data");
  }

  @Override
  public String toString() {
    return name;
  }
}
