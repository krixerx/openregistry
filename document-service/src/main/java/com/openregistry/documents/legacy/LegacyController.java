package com.openregistry.documents.legacy;

import com.openregistry.documents.config.Caller;
import com.openregistry.documents.records.FiledResponse;
import com.openregistry.documents.records.Owner;
import com.openregistry.documents.uploads.UploadsController;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The calls that go away with the last case on an old process version. */
@RestController
@RequestMapping("/v1/documents")
public class LegacyController {

  private final LegacyService service;

  public LegacyController(LegacyService service) {
    this.service = service;
  }

  @PostMapping("/store")
  ResponseEntity<FiledResponse> store(
      @Valid @RequestBody StoreRequest request, Authentication authentication) {
    return FiledResponse.of(service.store(request, Caller.of(authentication)));
  }

  @PostMapping("/import")
  ResponseEntity<FiledResponse> importRecord(@Valid @RequestBody ImportRequest request) {
    return FiledResponse.of(service.importRecord(request));
  }

  public record StoreRequest(
      @NotNull @Valid Owner owner,
      @NotNull String category,
      @NotBlank @Size(max = 255) @Pattern(regexp = UploadsController.NO_CONTROL_CHARACTERS)
          String filename,
      @NotBlank @Size(max = 255) String contentType,
      @NotNull String base64) {}

  /** One row of the backend's old table, which allowed an empty file name. */
  public record ImportRequest(
      @NotBlank @Size(max = 255) String id,
      @NotNull @Valid Owner owner,
      @NotBlank @Size(max = 63) String category,
      @NotNull @Size(max = 255) String filename,
      @NotNull @Size(max = 255) String contentType,
      @NotBlank @Size(max = 1024) String s3Key,
      @Size(max = 255) String uploaderUserId,
      @Size(max = 63) String systemCategory,
      @NotNull Instant createdAt) {}
}
