package com.openregistry.documents.templates;

import com.openregistry.documents.config.Caller;
import com.openregistry.documents.errors.Refusal;
import com.openregistry.documents.records.Document;
import com.openregistry.documents.records.DocumentFiling;
import com.openregistry.documents.records.DocumentFiling.Filed;
import com.openregistry.documents.records.Owner;
import com.openregistry.documents.rendering.PdfRenderer;
import com.openregistry.documents.rendering.RenderFailedException;
import com.openregistry.documents.rendering.RenderInput;
import com.openregistry.documents.storage.FileStore;
import com.openregistry.documents.templates.GenerationController.CreateRequest;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** Makes and files the PDFs. Neither stores nor logs the data it renders. */
@Service
public class GenerationService {

  private static final Logger LOG = LoggerFactory.getLogger(GenerationService.class);

  private final DocumentTemplates templates;
  private final RenderInput inputs;
  private final PdfRenderer renderer;
  private final FileStore files;
  private final DocumentFiling filing;

  public GenerationService(
      DocumentTemplates templates,
      RenderInput inputs,
      PdfRenderer renderer,
      FileStore files,
      DocumentFiling filing) {
    this.templates = templates;
    this.inputs = inputs;
    this.renderer = renderer;
    this.files = files;
    this.filing = filing;
  }

  /**
   * A repeated request gets the first document, even when its data differs, but never one made from
   * another template.
   */
  Filed create(CreateRequest request, Caller caller) {
    DocumentTemplate template =
        templates
            .find(request.template())
            .orElseThrow(() -> Refusal.badRequest("No such template."));
    if (!template.callers().contains(caller)) {
      throw new Refusal(HttpStatus.FORBIDDEN, "forbidden", "This caller may not use the template.");
    }
    Owner owner = request.owner();
    if (!template.owners().contains(owner.type())) {
      throw Refusal.badRequest("The template is not for this type of owner.");
    }
    String language =
        request.language() == null ? DocumentTemplate.DEFAULT_LANGUAGE : request.language();
    if (!template.languages().contains(language)) {
      throw Refusal.badRequest("The template does not exist in this language.");
    }
    List<String> invalid = template.invalidFields(request.data());
    if (!invalid.isEmpty()) {
      throw Refusal.badRequest(
          "Missing, unknown or invalid in data: " + String.join(", ", invalid) + ".");
    }
    String requestKey = request.requestKey() == null ? template.category() : request.requestKey();
    Optional<Document> filed = filing.find(owner, requestKey);
    if (filed.isPresent()) {
      return sameTemplate(new Filed(filed.get(), false), template);
    }
    byte[] pdf = render(template, language, request);
    Document document =
        Document.generated(
            owner,
            requestKey,
            template.category(),
            template.filename(language, request.data()),
            template.name(),
            request.requestedBy(),
            caller);
    files.put(document.getS3Key(), document.getContentType(), pdf);
    return sameTemplate(filing.file(document), template);
  }

  /** A document without a template is a certificate filed for a case on an old process version. */
  private static Filed sameTemplate(Filed filed, DocumentTemplate template) {
    String madeFrom = filed.document().getTemplate();
    if (madeFrom != null && !madeFrom.equals(template.name())) {
      throw new Refusal(
          HttpStatus.CONFLICT,
          "request_key_taken",
          "The owner already has a document from another template under this request key.");
    }
    return filed;
  }

  private byte[] render(DocumentTemplate template, String language, CreateRequest request) {
    Owner owner = request.owner();
    try {
      return renderer.render(
          template.file(language),
          inputs.build(owner.id(), language, template.markColour(), request.data()));
    } catch (RenderFailedException e) {
      LOG.error(
          "Rendering {} for {} {} failed: {}",
          template.file(language),
          owner.type(),
          owner.id(),
          e.getMessage());
      throw e.isTemporary()
          ? new Refusal(
              HttpStatus.SERVICE_UNAVAILABLE,
              "renderer_unavailable",
              "The renderer did not answer in time.")
          : new Refusal(HttpStatus.BAD_GATEWAY, "render_failed", "The PDF could not be made.");
    }
  }
}
