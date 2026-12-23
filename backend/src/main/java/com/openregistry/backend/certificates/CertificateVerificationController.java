package com.openregistry.backend.certificates;

import com.openregistry.backend.errors.ApiError;
import com.openregistry.backend.forms.RegistryClient;
import com.openregistry.backend.forms.RegistryException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/**
 * What the page behind a certificate's QR code shows, to anyone: the register's answer at this
 * moment, without a person's name, the reason of a withdrawal or who made it. The token from the QR
 * code only grants this reading (docs/security.md rule 3).
 */
@RestController
@RequestMapping("/api/public/certificates")
@Tag(name = "Certificates")
public class CertificateVerificationController {

  private static final Pattern TOKEN = Pattern.compile("^[A-Za-z0-9_-]{22}$");

  private final RegistryClient registry;

  public CertificateVerificationController(RegistryClient registry) {
    this.registry = registry;
  }

  /** The register entry as the public may see it. */
  public record VerifiedCertificate(
      @Schema(allowableValues = {"valid", "withdrawn"}) String status,
      @Schema(description = "The key of the service that issued it.") String serviceKey,
      String number,
      @Schema(description = "What it was issued for, such as a vehicle or a company.")
          String subject,
      @Schema(implementation = LocalDate.class) String issuedOn,
      @Schema(
              implementation = LocalDate.class,
              description = "Since when it is no longer valid; null while it is valid.")
          String withdrawnOn,
      @Schema(description = "What shapes the rosette printed on the certificate.")
          String rosetteSeed) {

    static VerifiedCertificate of(JsonNode entry) {
      return new VerifiedCertificate(
          text(entry, "status"),
          text(entry, "serviceKey"),
          text(entry, "number"),
          text(entry, "subject"),
          text(entry, "issuedOn"),
          text(entry, "withdrawnOn"),
          text(entry, "rosetteSeed"));
    }

    private static String text(JsonNode entry, String field) {
      return entry.path(field).asString(null);
    }
  }

  @GetMapping("/{token}")
  @Operation(
      summary = "Check a certificate",
      description =
          "Whether the certificate a QR code belongs to is valid or withdrawn, with the details to"
              + " compare with the paper. Anonymous; the token comes from the QR code and does not"
              + " expire.")
  @ApiResponse(
      responseCode = "200",
      description = "The certificate's entry in the register; a withdrawn one is an answer too.",
      content = @Content(schema = @Schema(implementation = VerifiedCertificate.class)))
  @ApiResponse(responseCode = "404", description = "No such certificate is in the register.")
  @ApiResponse(
      responseCode = "503",
      description =
          "The register cannot be reached (registry_unavailable); this says nothing about the"
              + " certificate.")
  public ResponseEntity<?> verify(
      @Parameter(description = "The token from the certificate's QR code.") @PathVariable
          String token) {
    Optional<VerifiedCertificate> certificate =
        TOKEN.matcher(token).matches()
            ? registry.verifyCertificate(token).map(VerifiedCertificate::of)
            : Optional.empty();
    if (certificate.isEmpty()) {
      return uncached(HttpStatus.NOT_FOUND, ApiError.forStatus(HttpStatus.NOT_FOUND));
    }
    return uncached(HttpStatus.OK, certificate.get());
  }

  @ExceptionHandler(RegistryException.class)
  ResponseEntity<?> registryFailed(RegistryException e) {
    return uncached(HttpStatus.SERVICE_UNAVAILABLE, BackofficeCertificateController.UNAVAILABLE);
  }

  private static ResponseEntity<?> uncached(HttpStatus status, Object body) {
    return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(body);
  }
}
