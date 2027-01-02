package com.openregistry.documents.uploads;

import com.openregistry.documents.config.Caller;
import com.openregistry.documents.records.FiledResponse;
import com.openregistry.documents.records.Owner;
import com.openregistry.documents.uploads.UploadService.StagedLink;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Uploads: links and staging for the backend, filing also for the engine. */
@RestController
@RequestMapping("/v1/uploads")
public class UploadsController {

  /** Postgres stores no NUL in a text. */
  public static final String NO_CONTROL_CHARACTERS = "\\P{Cc}*";

  private final UploadService uploadService;

  public UploadsController(UploadService uploadService) {
    this.uploadService = uploadService;
  }

  @PostMapping("/link")
  LinkResponse link(@Valid @RequestBody LinkRequest request) {
    StagedLink staged = uploadService.link(request);
    return new LinkResponse(
        staged.pendingKey(),
        staged.link().url(),
        staged.link().headers(),
        staged.link().validFor().toSeconds());
  }

  /** For MCP, which cannot reach the public storage address of a link. */
  @PostMapping("/stage")
  StageResponse stage(@Valid @RequestBody StageRequest request) {
    return new StageResponse(
        uploadService.stage(request), request.filename(), request.contentType());
  }

  @PostMapping("/file")
  ResponseEntity<FiledResponse> file(
      @Valid @RequestBody FileRequest request, Authentication authentication) {
    return FiledResponse.of(uploadService.file(request, Caller.of(authentication)));
  }

  public record LinkRequest(
      @UserSegment String userId,
      @NotBlank @Size(max = 255) @Pattern(regexp = NO_CONTROL_CHARACTERS) String filename,
      @NotNull String contentType,
      long size) {}

  public record LinkResponse(
      String pendingKey, String url, Map<String, String> headers, long expiresIn) {}

  public record StageRequest(
      @UserSegment String userId,
      @NotBlank @Size(max = 255) @Pattern(regexp = NO_CONTROL_CHARACTERS) String filename,
      @NotNull String contentType,
      @NotNull String category,
      @NotNull String base64) {}

  public record StageResponse(String pendingKey, String filename, String contentType) {}

  public record FileRequest(
      @NotNull @Valid Owner owner,
      @NotNull String pendingKey,
      @NotNull String category,
      @NotBlank @Size(max = 255) @Pattern(regexp = NO_CONTROL_CHARACTERS) String filename,
      @NotNull String contentType) {}
}
