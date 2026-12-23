package com.openregistry.backend.docs;

import com.openregistry.backend.errors.ApiError;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import io.swagger.v3.oas.models.security.OAuthFlow;
import io.swagger.v3.oas.models.security.OAuthFlows;
import io.swagger.v3.oas.models.security.Scopes;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import io.swagger.v3.oas.models.tags.Tag;
import java.util.List;
import java.util.Map;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The OpenAPI description of the citizen API (docs/api.md): its info, the Keycloak sign-in third
 * parties use, the security requirement of every JWT operation and the error envelope of every
 * refusal.
 */
@Configuration
public class OpenApiConfig {

  static final String SCHEME = "keycloak";

  private static final String DESCRIPTION =
      """
      The endpoints a citizen portal uses: the service list, starting a service, a case's tasks \
      and forms, documents, the state fee, co-signing and checking a certificate. With them a \
      third party can build its own portal on the same deployment; the engine itself is never \
      exposed.

      **Two security classes.** Paths under `/api/public/` are anonymous: either harmless \
      reference data or a capability link, where the token in the path is the permission. Every \
      other path needs a Keycloak access token for the signed-in person as \
      `Authorization: Bearer <token>`, with audience `openregistry-rest-api`. Sign users in with \
      the OpenID Connect authorization code flow with PKCE (S256); the caller acts as that person \
      and sees only their own cases and tasks.

      **Errors.** Every refusal answers with `{"code": "...", "message": "..."}`. The code is \
      stable and meant for programs (and translations); the message is English text for people \
      and may change. An id the caller may not see answers 404 exactly as an unknown one does.
      """;

  @Bean
  OpenAPI citizenApi(
      @Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri}") String issuer) {
    String oidc = issuer + "/protocol/openid-connect";
    return new OpenAPI()
        .info(new Info().title("OpenRegistry citizen API").version("1").description(DESCRIPTION))
        .servers(List.of(new Server().url("/")))
        .tags(
            List.of(
                tag("Services", "The services a person can start, and a service's flow."),
                tag("Cases", "The caller's own cases: list, history, drafts and payment link."),
                tag(
                    "Tasks and forms",
                    "The caller's open tasks, their forms, and starting, saving and submitting"
                        + " them."),
                tag(
                    "Notifications",
                    "What happened on the caller's cases, and which of it is read."),
                tag("Documents", "Uploading files to a case and downloading a case's documents."),
                tag(
                    "Payments",
                    "The state fee, reached through the payment link; the token is the"
                        + " permission."),
                tag(
                    "Co-signing",
                    "A co-signer's page, reached through the link sent to them; the token is the"
                        + " permission."),
                tag(
                    "Certificates",
                    "Whether a certificate is valid, for anyone who holds it; the token comes from"
                        + " its QR code.")))
        .components(
            new Components()
                .addSecuritySchemes(
                    SCHEME,
                    new SecurityScheme()
                        .type(SecurityScheme.Type.OAUTH2)
                        .description("Keycloak, authorization code with PKCE (S256).")
                        .flows(
                            new OAuthFlows()
                                .authorizationCode(
                                    new OAuthFlow()
                                        .authorizationUrl(oidc + "/auth")
                                        .tokenUrl(oidc + "/token")
                                        .scopes(
                                            new Scopes().addString("openid", "OpenID Connect"))))));
  }

  private static final String JSON = org.springframework.http.MediaType.APPLICATION_JSON_VALUE;

  private static Tag tag(String name, String description) {
    return new Tag().name(name).description(description);
  }

  /**
   * Security per operation, never at the root, so the public ones stay anonymous; every refusal is
   * the error envelope.
   */
  @Bean
  OpenApiCustomizer citizenApiSecurity() {
    return openApi -> {
      Map<String, Schema> errorSchemas = ModelConverters.getInstance(true).read(ApiError.class);
      errorSchemas.forEach(openApi.getComponents()::addSchemas);
      // Left behind by the JsonNode fields that carry their own schema; nothing refers to it.
      openApi.getComponents().getSchemas().remove("JsonNode");
      openApi.setSecurity(null);
      openApi
          .getPaths()
          .forEach(
              (path, item) ->
                  item.readOperations()
                      .forEach(operation -> secure(path.startsWith("/api/public/"), operation)));
    };
  }

  private static void secure(boolean anonymous, Operation operation) {
    if (operation.getResponses() == null) {
      operation.setResponses(new ApiResponses());
    }
    if (anonymous) {
      operation.setSecurity(null);
    } else {
      operation.setSecurity(List.of(new SecurityRequirement().addList(SCHEME, "openid")));
      operation
          .getResponses()
          .putIfAbsent(
              "401", new ApiResponse().description("No valid Bearer token (code unauthorized)."));
    }
    operation.getResponses().forEach((code, response) -> describe(code, response));
  }

  /**
   * Springdoc gives every response of a method returning {@code ResponseEntity<?>} a wildcard media
   * type and a bare object; here a refusal is the error envelope, a 204 has no body, and a body is
   * JSON.
   */
  private static void describe(String code, ApiResponse response) {
    if (code.charAt(0) >= '4') {
      response.setContent(
          new Content()
              .addMediaType(
                  JSON,
                  new MediaType().schema(new Schema<>().$ref("#/components/schemas/ApiError"))));
    } else if ("204".equals(code)) {
      response.setContent(null);
    } else if (response.getContent() != null && response.getContent().containsKey("*/*")) {
      MediaType body = response.getContent().remove("*/*");
      response.getContent().putIfAbsent(JSON, body);
    }
  }
}
