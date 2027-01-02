package com.openregistry.documents.templates;

import static com.openregistry.documents.uploads.UploadsController.NO_CONTROL_CHARACTERS;

import com.openregistry.documents.config.Caller;
import com.openregistry.documents.records.FiledResponse;
import com.openregistry.documents.records.Owner;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.node.ObjectNode;

/** Creates a PDF from an approved template and data, for the engine and the backend. */
@RestController
public class GenerationController {

  private final GenerationService generationService;

  public GenerationController(GenerationService generationService) {
    this.generationService = generationService;
  }

  @PostMapping("/v1/documents")
  ResponseEntity<FiledResponse> create(
      @Valid @RequestBody CreateRequest request, Authentication authentication) {
    return FiledResponse.of(generationService.create(request, Caller.of(authentication)));
  }

  /**
   * Without a language the document is in English; without a request key the owner gets one
   * document of the template's category.
   */
  public record CreateRequest(
      @NotNull String template,
      String language,
      @NotNull @Valid Owner owner,
      @Size(min = 1, max = 255) @Pattern(regexp = NO_CONTROL_CHARACTERS) String requestKey,
      @Size(min = 1, max = 255) @Pattern(regexp = NO_CONTROL_CHARACTERS) String requestedBy,
      @NotNull ObjectNode data) {

    /** A record's own text would hold the data and a certificate's token. */
    @Override
    public String toString() {
      return "CreateRequest[template=" + template + "]";
    }
  }
}
