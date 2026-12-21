package com.openregistry.backend.errors;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;

/**
 * The {@code {code, message}} envelope of every refusal that no controller words itself: the SPA
 * shows a translated text for the code (design D7 of support-spanish-language), so a code, once
 * published, is never renamed.
 */
@Schema(
    type = "object",
    description =
        "The error envelope of every refusal. The code is stable and meant for programs; the"
            + " message is English text for people.")
public record ApiError(
    @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "not_found") String code,
    @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String message) {

  private static final Map<Integer, ApiError> BY_STATUS =
      Map.of(
          400, new ApiError("bad_request", "The request was not accepted."),
          401, new ApiError("unauthorized", "Sign-in is required."),
          403, new ApiError("forbidden", "Access is not allowed."),
          404, new ApiError("not_found", "Not found."),
          405, new ApiError("method_not_allowed", "This method is not allowed here."),
          406, new ApiError("not_acceptable", "No acceptable response format."),
          413, new ApiError("payload_too_large", "The request is too large."),
          415, new ApiError("unsupported_media_type", "This content type is not accepted."),
          500, new ApiError("internal_error", "Something went wrong on the server."));

  public static ApiError forStatus(HttpStatusCode status) {
    ApiError known = BY_STATUS.get(status.value());
    if (known != null) {
      return known;
    }
    HttpStatus resolved = HttpStatus.resolve(status.value());
    String code =
        resolved == null ? "http_" + status.value() : resolved.name().toLowerCase(Locale.ROOT);
    return new ApiError(
        code,
        status.is5xxServerError()
            ? BY_STATUS.get(500).message()
            : "The request was refused (" + status.value() + ").");
  }

  /** Writes the envelope for {@code status}; the codes and messages are fixed ASCII literals. */
  public static void write(HttpServletResponse response, HttpStatusCode status) throws IOException {
    ApiError error = forStatus(status);
    response.setStatus(status.value());
    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
    response
        .getWriter()
        .write("{\"code\":\"" + error.code() + "\",\"message\":\"" + error.message() + "\"}");
  }
}
