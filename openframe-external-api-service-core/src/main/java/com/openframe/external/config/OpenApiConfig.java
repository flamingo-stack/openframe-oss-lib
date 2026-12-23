package com.openframe.external.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import io.swagger.v3.oas.models.responses.ApiResponse;
import org.springdoc.core.customizers.GlobalOpenApiCustomizer;
import org.springdoc.core.models.GroupedOpenApi;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

import static com.openframe.core.constants.HttpHeaders.X_API_KEY;

/**
 * OpenAPI/Swagger configuration for OpenFrame External API
 */
@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI openAPI() {
        return new OpenAPI()
            .info(new Info()
                .title("OpenFrame External API")
                .description("""
                    # OpenFrame External API
                    
                    This API provides programmatic access to OpenFrame platform functionality using API keys.
                    
                    ## Resources
                    
                    - **Devices** – list, filter, inspect, update status/nickname
                    - **Customers** – full CRUD incl. archiving
                    - **Tickets** – list, create, update, transition, assign, tag and annotate tickets, download their files (SaaS deployments)
                    - **Knowledge Base** – browse folders and articles, create/update/publish/archive articles, tag them and attach files
                    - **Logs** / **Tools** – read access and integration proxying; Fleet MDM answers the dashboard's Fleet endpoints for your own devices
                    
                    ## Authentication
                    
                    All endpoints require authentication using an API key. Include your API key in the `X-API-Key` header:
                    
                    ```
                    X-API-Key: ak_your_key_id.sk_your_secret_key
                    ```
                    
                    ## Rate Limiting
                    
                    API requests are rate-limited based on your API key configuration:
                    - **Per Minute**: 100 requests (default)
                    - **Per Hour**: 1,000 requests (default)
                    - **Per Day**: 10,000 requests (default)
                    
                    Rate limit headers are included in all responses:
                    - `X-RateLimit-Limit-Minute`: Maximum requests per minute
                    - `X-RateLimit-Remaining-Minute`: Remaining requests this minute
                    - `X-RateLimit-Limit-Hour`: Maximum requests per hour
                    - `X-RateLimit-Remaining-Hour`: Remaining requests this hour
                    
                    ## Error Handling
                    
                    The API uses standard HTTP status codes:
                    - `200` - Success
                    - `400` - Bad Request
                    - `401` - Unauthorized (invalid or missing API key)
                    - `403` - Forbidden (valid API key but insufficient permissions)
                    - `429` - Too Many Requests (rate limit exceeded)
                    - `500` - Internal Server Error
                    
                    ## Changelog
                    
                    - **1.9.0** – `GET /api/v1/tickets/{ticketId}/attachments/{attachmentId}/download-url`: a short-lived link
                      to download a file from the ticket's `attachments`.
                    - **1.8.0** – Alerts from other tools: `dedupKey` on `POST /api/v1/tickets`. While a ticket with the
                      same key is open, a repeat adds to it (`200`, `repeatCount` and `lastRepeatAt` grow, a note when the
                      alert changed) instead of opening a new ticket; `dedupKey`, `repeatCount` and `lastRepeatAt` in every
                      ticket response, and the `dedupKey` list filter.
                    - **1.7.0** – Tickets name the person who raised them: `requesterId` on create and update,
                      `DELETE /tickets/{id}/requester`, and `requesterId`, `requesterName`, `requesterSource` in every ticket.
                    - **1.6.0** – `updatedFrom` on `GET /api/v1/tickets`: tickets edited, moved or with a new message at or
                      after that time, so an integration can catch up after missed webhooks.
                    - **1.5.0** – PSA reference on tickets: `externalRef` (`system`, `id`, `url`) on create and in every ticket
                      response, `PUT`/`DELETE /api/v1/tickets/{id}/external-ref`, and the `externalSystem` + `externalId`
                      list filter. A reference belongs to one ticket; using it on another returns `409`.
                    - **1.4.0** – `GET /api/v1/tickets/{id}/conversation`: the ticket's conversation, client-visible messages
                      (chat and email) and internal notes in one cursor-paginated timeline, oldest first. Tickets created
                      through this API have `creationSource` `API`.
                    - **1.3.0** – Device `status` is lifecycle only (`PENDING`, `MANAGED`, `PENDING_DELETION`, `DELETED`, `ARCHIVED`);
                      a device is `MANAGED` once its agent and required tools are connected. `ONLINE`/`OFFLINE` in `statuses`
                      no longer match any device and are removed in the next release: filter on `connectivity` instead.
                    - **1.2.0** – `connectivity` (`ONLINE`/`OFFLINE`) on devices, as a list filter and on `/devices/filters`.
                    """)
                .version("1.9.0")
                .contact(new Contact()
                    .name("OpenFrame Team")
                    .email("support@openframe.com")
                    .url("https://docs.openframe.com"))
                .license(new License()
                    .name("MIT")
                    .url("https://opensource.org/licenses/MIT")))
            .servers(List.of(
                new Server()
                        .url("/external-api")
                    .description("Kubernetes Gateway server")
            ))
            .addSecurityItem(new SecurityRequirement()
                .addList("ApiKeyAuth"))
            .components(new io.swagger.v3.oas.models.Components()
                .addSecuritySchemes("ApiKeyAuth", new SecurityScheme()
                    .type(SecurityScheme.Type.APIKEY)
                    .in(SecurityScheme.In.HEADER)
                    .name(X_API_KEY)
                    .description("API key for authentication (format: ak_keyId.sk_secretKey)")));
    }

    @Bean
    public GroupedOpenApi externalApiGroup() {
        return GroupedOpenApi.builder()
                .group("external-api")
                .pathsToMatch("/tools/**", "/test/**", "/api/v1/**")
                .pathsToExclude("/actuator/**", "/api/core/**")
                .build();
    }

    /**
     * Responses every endpoint shares (gateway auth, rate limiting, server errors) are declared
     * once here instead of being copy-pasted onto each operation. Global, because a plain
     * OpenApiCustomizer bean is not applied to GroupedOpenApi docs (the ones Swagger UI serves).
     */
    @Bean
    public GlobalOpenApiCustomizer commonResponsesCustomizer() {
        return openApi -> openApi.getPaths().values().forEach(path -> path.readOperations().forEach(operation -> {
            var responses = operation.getResponses();
            responses.computeIfAbsent("400", code -> new ApiResponse().description("Invalid request parameters, body or cursor"));
            responses.computeIfAbsent("401", code -> new ApiResponse().description("Unauthorized - invalid or missing API key"));
            responses.computeIfAbsent("429", code -> new ApiResponse().description("Rate limit exceeded - see the X-RateLimit-* headers"));
            responses.computeIfAbsent("500", code -> new ApiResponse().description("Internal server error"));
        }));
    }
}
