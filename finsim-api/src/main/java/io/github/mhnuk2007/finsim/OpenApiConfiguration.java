package io.github.mhnuk2007.finsim;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.ArraySchema;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import java.util.List;
import java.util.function.Function;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** OpenAPI metadata for the platform REST API shown in Swagger UI. */
@Configuration
public class OpenApiConfiguration {

  /** Name of the optional operator bearer scheme on guarded administrative routes (#177). */
  static final String ADMIN_BEARER_SCHEME = "adminBearer";

  private record GuardedOperation(String path, Function<PathItem, Operation> accessor) {}

  /** Mutating administrative operations guarded in hosted {@code prod} deployments (#177). */
  private static final List<GuardedOperation> ADMIN_GUARDED_OPERATIONS =
      List.of(
          new GuardedOperation("/api/v1/networks", PathItem::getPost),
          new GuardedOperation("/api/v1/institutions", PathItem::getPost),
          new GuardedOperation("/api/v1/institutions/{id}", PathItem::getPatch),
          new GuardedOperation("/api/v1/networks/{networkId}/members", PathItem::getPost),
          new GuardedOperation(
              "/api/v1/networks/{networkId}/members/{institutionId}", PathItem::getDelete),
          new GuardedOperation("/api/v1/faults", PathItem::getPost),
          new GuardedOperation("/api/v1/faults", PathItem::getDelete),
          new GuardedOperation("/api/v1/faults/{faultId}", PathItem::getDelete));

  private static final String ADMIN_DISABLED_DESCRIPTION =
      "ADMIN_DISABLED: this administrative route is disabled on this deployment and the request"
          + " did not carry a valid admin bearer token.";

  @Bean
  public OpenAPI finSimOpenApi() {
    return new OpenAPI()
        .info(
            new Info()
                .title("FinSim API")
                .version("v1")
                .description(
                    "REST API for managing FinSim institutions, networks, and simulation platform resources."));
  }

  /** Documents network creation validation and responses that inference cannot express. */
  @Bean
  public OpenApiCustomizer networkCreationResponses() {
    return openApi -> {
      var path = openApi.getPaths().get("/api/v1/networks");
      if (path == null || path.getPost() == null) {
        return;
      }
      if (openApi.getComponents() == null) {
        openApi.setComponents(new Components());
      }
      openApi.getComponents().addSchemas("CreateNetworkRequest", networkCreationRequest());
      Schema<?> error = ensureErrorSchema(openApi);
      Schema<Object> network = new Schema<>();
      network.set$ref("#/components/schemas/Network");
      path.getPost()
          .setResponses(
              new ApiResponses()
                  .addApiResponse("201", response("Network created.", network))
                  .addApiResponse(
                      "200", response("Matching definition; current network returned.", network))
                  .addApiResponse("400", response("INVALID_INSTITUTION or INVALID_REQUEST.", error))
                  .addApiResponse("403", response(ADMIN_DISABLED_DESCRIPTION, error))
                  .addApiResponse(
                      "409",
                      response("NETWORK_ALREADY_EXISTS: different name or currencies.", error)));
    };
  }

  /**
   * Documents the optional admin bearer token and the 403 {@code ADMIN_DISABLED} response on
   * guarded administrative routes. Anonymous access stays listed because local development and
   * enabled toggles do not require the token.
   */
  @Bean
  public OpenApiCustomizer adminGuardDocumentation() {
    return openApi -> {
      if (openApi.getComponents() == null) {
        openApi.setComponents(new Components());
      }
      openApi
          .getComponents()
          .addSecuritySchemes(
              ADMIN_BEARER_SCHEME,
              new SecurityScheme()
                  .type(SecurityScheme.Type.HTTP)
                  .scheme("bearer")
                  .description(
                      "Optional operator token (FINSIM_ADMIN_TOKEN). Only checked on guarded"
                          + " administrative routes when their toggle is disabled."));
      Schema<?> error = ensureErrorSchema(openApi);
      for (GuardedOperation guarded : ADMIN_GUARDED_OPERATIONS) {
        PathItem item = openApi.getPaths() == null ? null : openApi.getPaths().get(guarded.path());
        Operation operation = item == null ? null : guarded.accessor().apply(item);
        if (operation == null) {
          continue;
        }
        operation.setSecurity(
            List.of(
                new SecurityRequirement(), new SecurityRequirement().addList(ADMIN_BEARER_SCHEME)));
        if (operation.getResponses() == null) {
          operation.setResponses(new ApiResponses());
        }
        if (!operation.getResponses().containsKey("403")) {
          operation
              .getResponses()
              .addApiResponse("403", response(ADMIN_DISABLED_DESCRIPTION, error));
        }
      }
    };
  }

  private static Schema<?> ensureErrorSchema(OpenAPI openApi) {
    var schemas = openApi.getComponents().getSchemas();
    if (schemas == null || !schemas.containsKey("Error")) {
      Schema<Object> errorSchema = new Schema<>();
      errorSchema.setType("object");
      errorSchema.addProperty("code", new StringSchema());
      errorSchema.addProperty("message", new StringSchema());
      errorSchema.setRequired(List.of("code", "message"));
      openApi.getComponents().addSchemas("Error", errorSchema);
    }
    Schema<Object> ref = new Schema<>();
    ref.set$ref("#/components/schemas/Error");
    return ref;
  }

  private static Schema<?> networkCreationRequest() {
    Schema<Object> request = new Schema<>();
    request.setType("object");
    request.setRequired(List.of("id", "name", "currencies"));
    request.addProperty("id", new StringSchema().pattern("^[a-z0-9][a-z0-9-]{1,62}$"));
    request.addProperty(
        "name",
        new StringSchema()
            .minLength(1)
            .maxLength(100)
            .pattern("\\S")
            .description(
                "Non-blank display name; validated before trimming, then stored trimmed."));
    ArraySchema currencies = new ArraySchema();
    currencies.setMinItems(1);
    currencies.setUniqueItems(false);
    currencies.setItems(new StringSchema().pattern("^[A-Z]{3}$"));
    currencies.setDescription("Currency set; order and duplicate entries are ignored.");
    request.addProperty("currencies", currencies);
    return request;
  }

  private static ApiResponse response(String description, Schema<?> schema) {
    return new ApiResponse()
        .description(description)
        .content(new Content().addMediaType("application/json", new MediaType().schema(schema)));
  }
}
