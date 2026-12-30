package com.openframe.gateway.service;

import com.openframe.data.document.tool.IntegratedTool;
import com.openframe.data.reactive.repository.tool.ReactiveIntegratedToolRepository;
import com.openframe.gateway.audit.GatewayAudit;
import com.openframe.gateway.config.CurlLoggingHandler;
import com.openframe.gateway.tenant.TenantRoutingHeaders;
import com.openframe.gateway.upstream.ToolUpstreamResolverRegistry;
import io.netty.handler.ssl.util.InsecureTrustManagerFactory;
import io.netty.util.AttributeKey;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;

import javax.net.ssl.SSLException;
import java.net.URI;
import java.time.Duration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static com.openframe.core.constants.HttpHeaders.*;
import static org.apache.commons.lang3.StringUtils.isNotBlank;
import static org.apache.commons.lang3.StringUtils.isNotEmpty;

@Service
@RequiredArgsConstructor
@Slf4j
public class RestProxyService {

    private static final AttributeKey<URI> TARGET_URI_KEY = AttributeKey.valueOf("target_uri");

    private static final String GENERIC_ERROR_MESSAGE = "An error occurred while processing the proxy request";

    private static final String FLEET_CAPABILITIES = "X-Fleet-Capabilities";

    private static final Set<String> FORWARDED_RESPONSE_HEADERS = Set.of(
            "content-type",
            "content-disposition",
            "location",
            "retry-after",
            "x-fleet-capabilities");

    private static final Set<HttpMethod> READ_METHODS = Set.of(HttpMethod.GET, HttpMethod.HEAD, HttpMethod.OPTIONS);

    private final ReactiveIntegratedToolRepository toolRepository;
    private final ToolUpstreamResolverRegistry upstreamRegistry;
    private final ToolApiKeyHeadersResolver apiKeyHeadersResolver;
    private final FleetEndpointAllowlist fleetEndpointAllowlist;
    private final GatewayAudit gatewayAudit;

    /**
     * Whether this gateway runs in shared multi-tenant routing mode. When true, a tool lookup with no
     * resolved tenant must NOT fall back to an unscoped query (it could return another tenant's tool
     * and credentials). Defaults false so single-tenant / OSS pods keep the unscoped lookup.
     */
    @Value("${openframe.gateway.tenant-routing.enabled:false}")
    private boolean tenantRoutingEnabled;

    public Mono<ResponseEntity<String>> proxyApiRequest(String toolId, ServerHttpRequest request, String body) {
        return findTool(toolId, request)
                .switchIfEmpty(Mono.error(new ToolNotFoundException(toolId)))
                .flatMap(tool -> {
                    if (!tool.isEnabled()) {
                        return Mono
                                .just(ResponseEntity.badRequest().body("Tool " + tool.getName() + " is not enabled"));
                    }

                    String toolPath = pathAfterToolPrefix(request, toolId);
                    if (!isProxyEndpointAllowed(toolId, request, toolPath)) {
                        ResponseEntity<String> refused = ResponseEntity.status(HttpStatus.FORBIDDEN)
                                .body("Endpoint not permitted for tool: " + toolId);
                        return gatewayAudit.recordToolEndpointRefused(tool, request, toolPath).thenReturn(refused);
                    }

                    URI targetUri = upstreamRegistry.resolve(toolId).resolveRest(tool, request, "/tools");
                    log.debug("Proxying api request for tool: {}, url: {}", toolId, targetUri);

                    HttpMethod method = request.getMethod();
                    Map<String, String> headers = buildApiRequestHeaders(tool);
                    addFleetTenantHeader(headers, toolId, request);

                    Mono<ResponseEntity<String>> work = proxy(tool, targetUri, method, headers, body);
                    if (READ_METHODS.contains(method)) {
                        return work;
                    }
                    Function<String, Mono<ResponseEntity<String>>> read = path ->
                            proxy(tool, targetUri.resolve(path), HttpMethod.GET, headers, null);
                    return gatewayAudit.runToolProxyCall(tool, request, toolPath, body, read, work);
                })
                .onErrorResume(ToolNotFoundException.class, e -> Mono.just(
                        ResponseEntity.status(HttpStatus.NOT_FOUND).body(e.getMessage())));
    }

    /**
     * Resolve the tool for this request. In multi-tenant mode
     * ({@code openframe.gateway.tenant-routing.enabled=true}) the trusted {@code X-Tenant-Id} header is
     * guaranteed non-blank by the upstream tenant-context enforcement, so the lookup is tenant-scoped
     * with no presence checks. In single-tenant mode headers are never read; the unscoped lookup is
     * correct (one tenant only).
     */
    private Mono<IntegratedTool> findTool(String toolId, ServerHttpRequest request) {
        if (tenantRoutingEnabled) {
            return toolRepository.findByTenantIdAndKey(TenantRoutingHeaders.tenantId(request), toolId);
        }
        return toolRepository.findByKey(toolId);
    }

    /**
     * The request path after the {@code /tools/{toolId}} prefix — the segment actually forwarded to
     * the tool (same slice {@link com.openframe.core.service.ProxyUrlResolver} proxies), matched
     * against the tool's endpoint allowlist.
     */
    private static String pathAfterToolPrefix(ServerHttpRequest request, String toolId) {
        String fullPath = request.getPath().value();
        String toolPath = "/tools/" + toolId;
        int idx = fullPath.indexOf(toolPath);
        String rest = idx >= 0 ? fullPath.substring(idx + toolPath.length()) : fullPath;
        return rest.isEmpty() ? "/" : rest;
    }

    /**
     * Whether the browser proxy may forward this request per the endpoint allowlist (see
     * {@link FleetEndpointAllowlist})
     */
    private boolean isProxyEndpointAllowed(String toolId, ServerHttpRequest request, String pathToProxy) {
        boolean allowed = fleetEndpointAllowlist.isAllowed(toolId, request.getMethod(), pathToProxy);
        if (!allowed) {
            log.warn("Blocked non-allowlisted endpoint for tool {}: {} {}", toolId, request.getMethod(), pathToProxy);
        }
        return allowed;
    }

    void addFleetTenantHeader(Map<String, String> headers, String toolId, ServerHttpRequest request) {
        if (!FleetEndpointAllowlist.FLEET_TOOL_ID.equals(toolId)) {
            return;
        }
        String tenantId = TenantRoutingHeaders.tenantId(request);
        if (isNotBlank(tenantId)) {
            headers.put(TenantRoutingHeaders.TENANT_ID_HEADER, tenantId);
        }
    }

    private Map<String, String> buildApiRequestHeaders(IntegratedTool tool) {
        Map<String, String> headers = new HashMap<>();
        headers.put(ACCEPT_CHARSET, "UTF-8");
        headers.put(ACCEPT_LANGUAGE, "en-US,en;q=0.9");
        headers.put(CONTENT_TYPE, APPLICATION_JSON);
        headers.put(ACCEPT, APPLICATION_JSON);
        headers.putAll(apiKeyHeadersResolver.resolve(tool));
        return headers;
    }

    /*
     * Currently if one device have valid open-frame machine JWT token, it can send
     * API request for other device.
     * TODO: implement device access validation after tool connection feature is
     * implemented.
     */
    public Mono<ResponseEntity<String>> proxyAgentRequest(String toolId, ServerHttpRequest request, String body) {
        return findTool(toolId, request)
                .switchIfEmpty(Mono.error(new ToolNotFoundException(toolId)))
                .flatMap(tool -> {
                    if (!tool.isEnabled()) {
                        ResponseEntity<String> response = ResponseEntity.badRequest()
                                .body("Tool " + tool.getName() + " is not enabled");
                        return Mono.just(response);
                    }

                    URI targetUri = upstreamRegistry.resolve(toolId).resolveRest(tool, request, "/tools/agent");
                    log.debug("Proxying agent request for tool: {}, url: {}", toolId, targetUri);

                    HttpMethod method = request.getMethod();
                    Map<String, String> headers = buildAgentRequestHeaders(request);

                    return proxy(tool, targetUri, method, headers, body);
                })
                .onErrorResume(ToolNotFoundException.class, e -> Mono.just(
                        ResponseEntity.status(HttpStatus.NOT_FOUND).body(e.getMessage())));
    }

    private Map<String, String> buildAgentRequestHeaders(ServerHttpRequest request) {
        Map<String, String> headers = new HashMap<>();
        headers.put(ACCEPT, APPLICATION_JSON);
        headers.put(CONTENT_TYPE, APPLICATION_JSON);

        HttpHeaders requestHeaders = request.getHeaders();
        String toolAuthorisation = requestHeaders.getFirst("Tool-Authorization");
        if (isNotBlank(toolAuthorisation)) {
            headers.put(AUTHORIZATION, toolAuthorisation);
        }
        String fleetCapabilities = requestHeaders.getFirst(FLEET_CAPABILITIES);
        if (isNotBlank(fleetCapabilities)) {
            headers.put(FLEET_CAPABILITIES, fleetCapabilities);
        }
        return headers;
    }

    private Mono<ResponseEntity<String>> proxy(
            IntegratedTool tool,
            URI targetUri,
            HttpMethod method,
            Map<String, String> proxyHeaders,
            String body) {
        WebClient.RequestBodySpec requestSpec = webClient(targetUri)
                .method(method)
                .uri(targetUri)
                .headers(headers -> headers.setAll(proxyHeaders));

        if (isNotEmpty(body)) {
            requestSpec.bodyValue(body);
        }

        Mono<ResponseEntity<String>> monoResponseEntity;
        try {
            monoResponseEntity = requestSpec
                    .exchangeToMono(response -> response.toEntity(String.class))
                    .timeout(Duration.ofSeconds(60))
                    .map(upstream -> ResponseEntity.status(upstream.getStatusCode())
                            .headers(headers -> forwardHeaders(upstream.getHeaders(), headers))
                            .body(upstream.getBody()))
                    .onErrorResume(this::buildErrorResponse)
                    .doOnSuccess(_ -> log.debug("Successfully proxied request to {}", tool.getName()))
                    .doOnError(error -> log.error("Failed to proxy request to {}: {}", tool.getName(),
                            error.getMessage(), error));
        } catch (Exception e) {
            log.error("Failed to proxy request to {}: {}", tool.getName(), e.getMessage(), e);
            return Mono.just(ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(GENERIC_ERROR_MESSAGE));
        }
        return monoResponseEntity;
    }

    private static void forwardHeaders(HttpHeaders from, HttpHeaders to) {
        from.forEach((name, values) -> {
            if (FORWARDED_RESPONSE_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
                to.addAll(name, values);
            }
        });
    }

    WebClient webClient(URI targetUri) {
        return WebClient.builder()
                .clientConnector(new ReactorClientHttpConnector(buildHttpClient(targetUri)))
                .codecs(configurer -> configurer
                        .defaultCodecs()
                        .maxInMemorySize(16 * 1024 * 1024)) // Increase to 16MB
                .build();
    }

    private HttpClient buildHttpClient(URI targetUri) {
        return HttpClient.create()
                .responseTimeout(Duration.ofSeconds(60))
                .option(io.netty.channel.ChannelOption.CONNECT_TIMEOUT_MILLIS, 30000)
                .option(io.netty.channel.ChannelOption.SO_LINGER, 0)
                .option(io.netty.channel.ChannelOption.TCP_NODELAY, true)
                // Configure decoder for larger responses
                .httpResponseDecoder(spec -> spec
                        .maxHeaderSize(16384)
                        .maxInitialLineLength(16384))
                .secure(sslSpec -> {
                    try {
                        sslSpec.sslContext(io.netty.handler.ssl.SslContextBuilder.forClient()
                                .trustManager(InsecureTrustManagerFactory.INSTANCE)
                                .build());
                    } catch (SSLException e) {
                        log.error("Error configuring SSL context: {}", e.getMessage());
                    }
                })
                .doOnConnected(conn -> {
                    conn.channel().attr(TARGET_URI_KEY).set(targetUri);
                    conn.addHandlerFirst("curl-logger", new CurlLoggingHandler());
                });
    }

    private Mono<ResponseEntity<String>> buildErrorResponse(Throwable e) {
        log.error("Error while proxying request: {}", e.getMessage(), e);
        return Mono.just(ResponseEntity.status(500).body(GENERIC_ERROR_MESSAGE));
    }

    private static class ToolNotFoundException extends RuntimeException {
        ToolNotFoundException(String toolId) {
            super("Tool not found: " + toolId);
        }
    }
}
