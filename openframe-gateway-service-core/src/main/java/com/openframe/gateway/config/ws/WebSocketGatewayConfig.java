package com.openframe.gateway.config.ws;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

import tools.jackson.databind.ObjectMapper;
import com.openframe.gateway.audit.GatewayAudit;
import com.openframe.gateway.config.ws.nats.session.NatsSubjectFilter;
import com.openframe.gateway.metrics.GatewayTrafficMetrics;
import com.openframe.gateway.security.access.MeshCentralDeviceScope;
import com.openframe.gateway.tenant.NamespaceRewriteGatewayFilter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.reactive.socket.client.WebSocketClient;
import org.springframework.web.reactive.socket.server.WebSocketService;

import java.util.Set;

@Configuration
@RequiredArgsConstructor
@Slf4j
public class WebSocketGatewayConfig {

    public static final String TOOLS_AGENT_WS_ENDPOINT_PREFIX = "/ws/tools/agent";
    public static final String TOOLS_API_WS_ENDPOINT_PREFIX = "/ws/tools";
    public static final String NATS_WS_ENDPOINT_PATH = "/ws/nats";
    public static final String NATS_API_WS_ENDPOINT_PATH = "/ws/nats-api";
    public static final String NATS_WS_ROUTE_ID = "nats_websocket_route";
    public static final String NATS_API_WS_ROUTE_ID = "nats_api_websocket_route";
    /** The routes that reach NATS; the NATS subject filter keys off the route Spring matched, not the path. */
    public static final Set<String> NATS_ROUTE_IDS = Set.of(NATS_WS_ROUTE_ID, NATS_API_WS_ROUTE_ID);

    @Bean
    public RouteLocator customRouteLocator(
            RouteLocatorBuilder builder,
            ToolApiWebSocketProxyUrlFilter toolApiWebSocketProxyUrlFilter,
            ToolAgentWebSocketProxyUrlFilter toolAgentWebSocketProxyUrlFilter,
            NamespaceRewriteGatewayFilter namespaceRewriteFilter,
            @Value("${nats-ws-url}") String natsWsUrl
    ) {
        return builder.routes()
                .route("agent_gateway_websocket_route", r -> r
                        .path(TOOLS_AGENT_WS_ENDPOINT_PREFIX + "{toolId}/**")
                        .filters(f -> f.filter(toolAgentWebSocketProxyUrlFilter))
                        .uri("no://op"))
                .route("api_gateway_websocket_route", r -> r
                        .path(TOOLS_API_WS_ENDPOINT_PREFIX + "{toolId}/**")
                        .filters(f -> f.filter(toolApiWebSocketProxyUrlFilter))
                        .uri("no://op"))
                // nats-ws-url carries a namespace placeholder on a shared multi-tenant pod; the filter
                // rewrites it to the calling tenant's namespace per request (no-op on single-tenant pods).
                .route(NATS_WS_ROUTE_ID, r -> r
                        .path(NATS_WS_ENDPOINT_PATH)
                        .filters(f -> f.filter(namespaceRewriteFilter))
                        .uri(natsWsUrl))
                .route(NATS_API_WS_ROUTE_ID, r -> r
                        .path(NATS_API_WS_ENDPOINT_PATH)
                        .filters(f -> f.filter(namespaceRewriteFilter))
                        .uri(natsWsUrl))
                .build();
    }

    @Bean
    @Primary
    public WebSocketClient proxyCleanupWebSocketClient(
            @Qualifier("reactorNettyWebSocketClient") WebSocketClient delegate,
            WebSocketLoggingProperties loggingProperties,
            @Value("${openframe.gateway.websocket.proxy-cleanup.enabled:false}") boolean cleanupEnabled) {
        boolean frameLogging = loggingProperties.isFramePayloadLoggingEnabled();
        if (cleanupEnabled || frameLogging) {
            log.info("WebSocket proxy wrapper ENABLED (cleanup={}, frameLogging={})", cleanupEnabled, frameLogging);
            return new ProxySessionCleanupWebSocketClient(delegate, loggingProperties, cleanupEnabled);
        }
        log.info("WebSocket proxy wrapper DISABLED");
        return delegate;
    }

    @Bean
    @Primary
    public WebSocketService webSocketServiceDecorator(
            RequestJwtClaimsReader requestJwtClaimsReader,
            WebSocketService defaultWebSocketService,
            GatewayTrafficMetrics gatewayTrafficMetrics,
            WebSocketLoggingProperties webSocketLoggingProperties,
            MeshControlCommandProperties meshControlCommandProperties,
            ObjectMapper objectMapper,
            RelayAccessWatcher relayAccessWatcher,
            RemoteSessionCapProperties remoteSessionCapProperties,
            NatsSubjectFilter natsSubjectFilter,
            GatewayAudit gatewayAudit,
            MeshCentralDeviceScope meshCentralDeviceScope
    ) {
        log.info("MeshCentral control command allowlist: enabled={} enforce={} actions={}",
                meshControlCommandProperties.isEnabled(), meshControlCommandProperties.isEnforce(),
                meshControlCommandProperties.getAllowedActions());
        return new WebSocketServiceSecurityDecorator(defaultWebSocketService, requestJwtClaimsReader,
                gatewayTrafficMetrics, webSocketLoggingProperties, meshControlCommandProperties, objectMapper,
                relayAccessWatcher, remoteSessionCapProperties, natsSubjectFilter, gatewayAudit,
                meshCentralDeviceScope);
    }



}
