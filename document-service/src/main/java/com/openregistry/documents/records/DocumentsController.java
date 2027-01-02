package com.openregistry.documents.records;

import com.openregistry.documents.storage.FileStore;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The records and download links, for the backend only. */
@RestController
@RequestMapping("/v1/documents")
public class DocumentsController {

  private final DocumentService documentService;

  public DocumentsController(DocumentService documentService) {
    this.documentService = documentService;
  }

  @GetMapping("/{id}")
  DocumentResponse get(@PathVariable String id) {
    return DocumentResponse.of(documentService.get(id));
  }

  /** Oldest first. A POST, because the owners would not fit into an address. */
  @PostMapping("/search")
  SearchResponse search(@Valid @RequestBody SearchRequest request) {
    return new SearchResponse(
        documentService.search(request.owners()).stream().map(DocumentResponse::of).toList());
  }

  @PostMapping("/{id}/download-link")
  DownloadLinkResponse downloadLink(@PathVariable String id) {
    FileStore.Link link = documentService.downloadLink(id);
    return new DownloadLinkResponse(link.url(), link.validFor().toSeconds());
  }

  public record SearchRequest(
      @NotNull @Size(min = 1, max = 1000) List<@NotNull @Valid Owner> owners) {}

  public record SearchResponse(List<DocumentResponse> documents) {}

  public record DownloadLinkResponse(String url, long expiresIn) {}

  /** A record without its storage key, which stays inside this service. */
  public record DocumentResponse(
      String id,
      Owner owner,
      String category,
      String filename,
      String contentType,
      String uploaderUserId,
      String requestedBy,
      Instant createdAt) {

    static DocumentResponse of(Document d) {
      return new DocumentResponse(
          d.getId(),
          d.getOwner(),
          d.getCategory(),
          d.getFilename(),
          d.getContentType(),
          d.getUploaderUserId(),
          d.getRequestedBy(),
          d.getCreatedAt());
    }
  }
}
