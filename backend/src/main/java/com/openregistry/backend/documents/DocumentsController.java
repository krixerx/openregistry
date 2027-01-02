package com.openregistry.backend.documents;

import com.openregistry.backend.documents.DocumentServiceClient.DownloadUrl;
import com.openregistry.backend.documents.DocumentServiceClient.UploadLink;
import com.openregistry.backend.security.CaseAccessService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Upload, download and lists of documents, from the document service. This class decides who may
 * see what (docs/security.md rule 6).
 */
@RestController
@RequestMapping("/api/documents")
@Tag(name = "Documents")
public class DocumentsController {

  private final DocumentServiceClient documentServiceClient;
  private final CaseAccessService caseAccessService;

  public DocumentsController(
      DocumentServiceClient documentServiceClient, CaseAccessService caseAccessService) {
    this.documentServiceClient = documentServiceClient;
    this.caseAccessService = caseAccessService;
  }

  @PostMapping("/upload-url")
  @Operation(
      summary = "Get an upload URL for a file",
      description =
          "A presigned URL to PUT one file straight to storage, valid for five "
              + "minutes. Send exactly the returned headers and the declared size, or "
              + "storage refuses the upload. Pass the returned key, as pendingKey with "
              + "filename and contentType, as the value of the form's file field. "
              + "Accepted types: application/pdf, image/jpeg, image/png.")
  @ApiResponse(
      responseCode = "200",
      description = "Where and how to upload.",
      content = @Content(schema = @Schema(implementation = UploadUrlResponse.class)))
  @ApiResponse(
      responseCode = "400",
      description =
          "A field is missing, the type is not accepted, or the size is out of "
              + "range (bad_request).")
  public ResponseEntity<?> mintUploadUrl(@RequestBody UploadUrlRequest req) {
    if (req == null || req.filename() == null || req.contentType() == null) {
      return badRequest("filename and contentType are required.");
    }
    String userId = caseAccessService.callerUsername();
    if (userId == null) {
      return noUser();
    }
    UploadLink link =
        documentServiceClient.uploadLink(userId, req.filename(), req.contentType(), req.size());
    return ResponseEntity.ok(
        new UploadUrlResponse(link.pendingKey(), link.url(), link.headers(), link.expiresIn()));
  }

  /**
   * For MCP, which cannot reach the public storage address of a presigned URL. The {@code
   * pendingKey} then goes into the form like that of an upload.
   */
  @PostMapping("/stage")
  @Operation(
      summary = "Upload a small file in the request",
      description =
          "Stores a base64-encoded file as a staged upload, for clients that "
              + "cannot PUT to the presigned URL. Pass the returned pendingKey, with "
              + "filename and contentType, as the value of the form's file field.")
  @ApiResponse(
      responseCode = "200",
      description = "The staged file.",
      content = @Content(schema = @Schema(implementation = StagePendingResponse.class)))
  @ApiResponse(
      responseCode = "400",
      description =
          "A field is missing, the type or category is not accepted, the base64 "
              + "is not decodable, or the size is out of range (bad_request).")
  public ResponseEntity<?> stagePending(@RequestBody StagePendingRequest req) {
    if (req == null
        || req.filename() == null
        || req.contentType() == null
        || req.category() == null
        || req.base64() == null) {
      return badRequest("filename, contentType, category, and base64 are required.");
    }
    String userId = caseAccessService.callerUsername();
    if (userId == null) {
      return noUser();
    }
    String key =
        documentServiceClient.stage(
            userId, req.filename(), req.contentType(), req.category(), req.base64());
    return ResponseEntity.ok(new StagePendingResponse(key, req.filename(), req.contentType()));
  }

  /** Of the cases the caller started, newest first. */
  @GetMapping("/mine")
  @Operation(
      summary = "List the caller's documents",
      description = "Every document of every case the caller started, newest first.")
  @ApiResponse(
      responseCode = "200",
      description = "The documents.",
      content =
          @Content(
              array = @ArraySchema(schema = @Schema(implementation = CaseDocumentEntry.class))))
  public ResponseEntity<?> listMyDocuments() {
    List<String> caseIds = caseAccessService.ownCaseIds();
    if (caseIds.isEmpty()) {
      return ResponseEntity.ok(List.of());
    }
    List<CaseDocumentEntry> out =
        documentServiceClient.ofCases(caseIds).stream()
            .sorted(Comparator.comparing(StoredDocument::createdAt).reversed())
            .map(
                d ->
                    new CaseDocumentEntry(
                        d.id(),
                        d.caseId(),
                        d.category(),
                        d.filename(),
                        d.contentType(),
                        DateTimeFormatter.ISO_INSTANT.format(d.createdAt())))
            .toList();
    return ResponseEntity.ok(out);
  }

  @GetMapping("/{processInstanceId}")
  @Operation(
      summary = "List a case's documents",
      description = "The documents of one of the caller's cases, oldest first.")
  @ApiResponse(
      responseCode = "200",
      description = "The documents.",
      content =
          @Content(array = @ArraySchema(schema = @Schema(implementation = DocumentEntry.class))))
  @ApiResponse(responseCode = "404", description = "No such case, or not the caller's.")
  public ResponseEntity<?> listAttachments(@PathVariable String processInstanceId) {
    if (!caseAccessService.canAccessCase(processInstanceId)) {
      return caseNotFound();
    }
    List<DocumentEntry> out =
        documentServiceClient.ofCases(List.of(processInstanceId)).stream()
            .map(
                d ->
                    new DocumentEntry(
                        d.id(),
                        d.category(),
                        d.filename(),
                        d.contentType(),
                        DateTimeFormatter.ISO_INSTANT.format(d.createdAt()),
                        d.uploaderUserId()))
            .toList();
    return ResponseEntity.ok(out);
  }

  @GetMapping("/attachments/{attachmentId}/download-url")
  @Operation(
      summary = "Get a download URL for a document",
      description =
          "A presigned URL to GET one document of one of the caller's cases, "
              + "valid for 60 seconds.")
  @ApiResponse(
      responseCode = "200",
      description = "Where to download.",
      content = @Content(schema = @Schema(implementation = DownloadUrl.class)))
  @ApiResponse(responseCode = "404", description = "No such document, or not the caller's.")
  public ResponseEntity<?> mintDownloadUrl(@PathVariable String attachmentId) {
    // The same answer for an unknown id and a case of someone else.
    Optional<DownloadUrl> link =
        documentServiceClient
            .find(attachmentId)
            .filter(d -> d.caseId() != null && caseAccessService.canAccessCase(d.caseId()))
            .flatMap(d -> documentServiceClient.downloadLink(d.id()));
    return link.<ResponseEntity<?>>map(ResponseEntity::ok)
        .orElseGet(
            () ->
                ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(new ErrorResponse("not_found", "No such attachment.")));
  }

  private static ResponseEntity<?> noUser() {
    return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
        .body(new ErrorResponse("no_user", "No authenticated user."));
  }

  private static ResponseEntity<?> badRequest(String message) {
    return ResponseEntity.badRequest().body(new ErrorResponse("bad_request", message));
  }

  /** The same answer as for a missing case. */
  private static ResponseEntity<?> caseNotFound() {
    return ResponseEntity.status(HttpStatus.NOT_FOUND)
        .body(new ErrorResponse("not_found", "No such case."));
  }

  public record UploadUrlRequest(String filename, String contentType, long size) {}

  public record UploadUrlResponse(
      String key, String url, Map<String, String> headers, long expiresIn) {}

  /** Storage keys are never sent to a client. */
  public record AttachmentResponse(String attachmentId) {}

  public record DocumentEntry(
      String id,
      String category,
      String filename,
      String contentType,
      String createdAt,
      String uploaderUserId) {}

  public record CaseDocumentEntry(
      String id,
      String processInstanceId,
      String category,
      String filename,
      String contentType,
      String createdAt) {}

  public record StagePendingRequest(
      String filename, String contentType, String category, String base64) {}

  public record StagePendingResponse(String pendingKey, String filename, String contentType) {}

  public record ErrorResponse(String code, String message) {}
}
