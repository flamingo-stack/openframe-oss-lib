package com.openframe.gateway.config.ws;

import tools.jackson.databind.ObjectMapper;
import com.openframe.data.document.tool.IntegratedToolId;
import com.openframe.gateway.audit.GatewayAudit;
import com.openframe.gateway.audit.GatewayAudit.TunnelAudit;
import com.openframe.gateway.config.ws.nats.session.NatsSubjectFilter;
import com.openframe.gateway.metrics.GatewayTrafficMetrics;
import com.openframe.gateway.metrics.WebSocketKind;
import com.openframe.gateway.security.access.MeshCentralDeviceGuard;
import com.openframe.gateway.security.access.MeshCentralDeviceScope;
import com.openframe.gateway.tenant.TenantRoutingHeaders;
import io.netty.handler.codec.http.websocketx.WebSocketCloseStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.web.reactive.socket.CloseStatus;
import org.springframework.web.reactive.socket.WebSocketHandler;
import org.springframework.web.reactive.socket.WebSocketSession;
import org.springframework.web.reactive.socket.server.WebSocketService;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.Disposable;
import reactor.core.Disposables;
import reactor.core.publisher.Mono;
import reactor.util.context.ContextView;

import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.openframe.gateway.config.ws.ToolWebSocketProxyUrlFilter.TOOL_ATTR;
import static com.openframe.gateway.config.ws.WebSocketGatewayConfig.*;

/** Applies route-specific access checks and monitors authenticated WebSocket sessions until they close. */
@RequiredArgsConstructor
@Slf4j
public class WebSocketServiceSecurityDecorator implements WebSocketService {

    private static final String LOG_PREFIX = "Debug ws sessionId={} path={} sub={} | ";

    public static final long CLOCK_SKEW_SECONDS = 60; // align with Spring Security default skew

    private static final String RELAY_ENDPOINT = "/meshrelay.ashx";

    private static final Map<CloseStatus, CloseReason> REASONS_BY_STATUS = Map.of(
            CloseStatus.PROTOCOL_ERROR, CloseReason.REMOTE_SIDE,
            CloseStatus.GOING_AWAY, CloseReason.PAGE_CLOSED,
            CloseStatus.NORMAL.withReason("Normal closure"), CloseReason.PAGE_CLOSED,
            nettyStatus(WebSocketCloseStatus.EMPTY), CloseReason.TECHNICIAN_LOST,
            CloseStatus.NO_CLOSE_FRAME, CloseReason.TECHNICIAN_LOST,
            nettyStatus(WebSocketCloseStatus.ABNORMAL_CLOSURE), CloseReason.MESHCENTRAL_LOST,
            nettyStatus(WebSocketCloseStatus.PROTOCOL_ERROR), CloseReason.MESHCENTRAL_LOST,
            nettyStatus(WebSocketCloseStatus.NORMAL_CLOSURE), CloseReason.MESHCENTRAL_LOST);

    private final WebSocketService defaultWebSocketService;
    private final RequestJwtClaimsReader requestJwtReader;
    private final GatewayTrafficMetrics gatewayTrafficMetrics;
    private final WebSocketLoggingProperties loggingProperties;
    private final MeshControlCommandProperties meshControlProperties;
    private final ObjectMapper objectMapper;
    private final RelayAccessWatcher relayAccessWatcher;
    private final RemoteSessionCapProperties remoteSessionCapProperties;
    private final NatsSubjectFilter natsSubjectFilter;
    private final GatewayAudit gatewayAudit;
    /** Which customer a MeshCentral device belongs to, for a limited person's control channel. */
    private final MeshCentralDeviceScope meshCentralDeviceScope;

    private static CloseStatus nettyStatus(WebSocketCloseStatus status) {
        return new CloseStatus(status.code(), status.reasonText());
    }

    @Override
    public Mono<Void> handleRequest(ServerWebExchange exchange, WebSocketHandler defaultWebSocketHandler) {
        String path = exchange.getRequest().getPath().value();

        if (isSecuredEndpoint(path)) {
            return defaultWebSocketService.handleRequest(exchange, session -> Mono.deferContextual(context ->
                    handleSecuredSession(exchange, session, path, defaultWebSocketHandler, context)));
        } else {
            return defaultWebSocketService.handleRequest(exchange, defaultWebSocketHandler);
        }
    }

    private Mono<Void> handleSecuredSession(ServerWebExchange exchange, WebSocketSession session, String path,
                                            WebSocketHandler defaultWebSocketHandler, ContextView context) {
        String sub = requestJwtReader.getSubject(exchange).orElse("-");
        boolean debugPath = loggingProperties.isDebugPath(path);
        TunnelAudit tunnelAudit = isToolOpenedFromBrowser(path) && isRelayPath(path)
                ? gatewayAudit.newTunnelAudit(exchange.getRequest()) : null;
        SecuredWebSocket socket = new SecuredWebSocket(exchange, session, path, sub, debugPath, tunnelAudit);

        try {
            registerSessionLifecycle(socket, context);
            Mono<Void> handled = defaultWebSocketHandler.handle(decorateSession(socket, context));
            return auditSessionStart(socket).then(handled);
        } catch (Exception e) {
            return closeAfterSetupFailure(socket, e);
        }
    }

    private static boolean isToolOpenedFromBrowser(String path) {
        return path.startsWith(TOOLS_API_WS_ENDPOINT_PREFIX + "/")
                && !path.startsWith(TOOLS_AGENT_WS_ENDPOINT_PREFIX + "/");
    }

    private void registerSessionLifecycle(SecuredWebSocket socket, ContextView context) {
        Instant expiresAt = requestJwtReader.getExpiration(socket.getExchange());
        WebSocketKind kind = isRelayPath(socket.getPath()) ? WebSocketKind.RELAY : WebSocketKind.CHANNEL;
        gatewayTrafficMetrics.webSocketOpened(socket.getSessionId(), socket.getPath(), socket.getSub());
        Disposable expiry = kind == WebSocketKind.RELAY
                ? guardRelay(socket, expiresAt, context)
                : scheduleExpiryClose(socket, expiresAt);
        processSessionClosedEvent(socket, kind, expiry, context);
    }

    private WebSocketSession decorateSession(SecuredWebSocket socket, ContextView context) {
        ServerWebExchange exchange = socket.getExchange();
        String path = socket.getPath();
        WebSocketSession delegate = socket.getSession();
        boolean filtersMeshCommands = meshControlProperties.isEnabled() && meshControlProperties.isControlPath(path);
        if (filtersMeshCommands) {
            delegate = new MeshControlFilteringWebSocketSessionDecorator(
                    delegate, path, tenantId(exchange), meshControlProperties, objectMapper, exchange.getRequest(),
                    gatewayAudit, context);
        }
        Optional<MeshCentralDeviceGuard> deviceGuard = MeshCentralDeviceGuard.of(exchange);
        if (deviceGuard.isPresent()) {
            // Left by the authorization for a person limited to some customers on the control channel only
            delegate = new MeshControlDeviceScopeWebSocketSessionDecorator(
                    delegate, path, deviceGuard.get(), meshCentralDeviceScope, objectMapper);
        }
        if (natsSubjectFilter.isEnabledFor(exchange)) {
            delegate = natsSubjectFilter.decorate(exchange, delegate, path, tenantId(exchange), context);
        }
        return withFrameLogging(delegate, path, exchange);
    }

    private Mono<Void> auditSessionStart(SecuredWebSocket socket) {
        if (socket.getTunnelAudit() != null) {
            return socket.getTunnelAudit().recordStart();
        }
        String path = socket.getPath();
        ServerWebExchange exchange = socket.getExchange();
        return isToolOpenedFromBrowser(path) && !isOpenedAutomatically(path)
                ? gatewayAudit.recordToolSessionStart(exchange.getRequiredAttribute(TOOL_ATTR), exchange.getRequest())
                : Mono.empty();
    }

    private boolean isOpenedAutomatically(String path) {
        boolean liveQueryResults = IntegratedToolId.FLEET_SERVER_ID.getValue().equals(toolFromPath(path));
        return liveQueryResults || meshControlProperties.isControlPath(path);
    }

    private Mono<Void> closeAfterSetupFailure(SecuredWebSocket socket, Exception failure) {
        log.warn(LOG_PREFIX + "WebSocket session setup failed, closing",
                socket.getSessionId(), socket.getPath(), socket.getSub(), failure);
        return socket.getSession().close();
    }

    private WebSocketSession withFrameLogging(WebSocketSession session, String path, ServerWebExchange exchange) {
        return loggingProperties.isFramePath(path)
                ? new LoggingWebSocketSessionDecorator(session, path, tenantId(exchange), loggingProperties)
                : session;
    }

    private Disposable guardRelay(SecuredWebSocket socket, Instant expiresAt, ContextView context) {
        if (socket.isDebugPath()) {
            log.debug(LOG_PREFIX + "relay session opened, closing at the remote session cap",
                    socket.getSessionId(), socket.getPath(), socket.getSub());
        }
        long capSeconds = remoteSessionCapProperties.getMaxDurationSeconds();
        Disposable capClose = scheduleSessionRemoveJob(socket, capSeconds, CloseReason.SESSION_CAP);
        Disposable deviceWatch = watchRelayDevice(socket, expiresAt, context);
        return Disposables.composite(capClose, deviceWatch);
    }

    private Disposable watchRelayDevice(SecuredWebSocket socket, Instant expiresAt, ContextView context) {
        Instant firstCheckAt = expiresAt.plusSeconds(CLOCK_SKEW_SECONDS);
        return requestJwtReader.getMachineId(socket.getExchange())
                .map(machineId -> relayDevice(socket, machineId))
                .map(device -> relayAccessWatcher.watch(socket.getSession(), device, firstCheckAt, context))
                .orElseGet(Disposables::disposed);
    }

    private static RelayDevice relayDevice(SecuredWebSocket socket, String machineId) {
        String tenantId = tenantId(socket.getExchange());
        return new RelayDevice(tenantId, machineId);
    }

    /* TODO: avoid hardcoded paths.
        Relay on spring security to verify that endpoint is available with token or no token.
        Then if request have token, we should run session remove job etc.
    */
    private boolean isSecuredEndpoint(String path) {
        return Set.of(TOOLS_API_WS_ENDPOINT_PREFIX, TOOLS_AGENT_WS_ENDPOINT_PREFIX, NATS_WS_ENDPOINT_PATH, NATS_API_WS_ENDPOINT_PATH)
                .stream()
                .anyMatch(path::startsWith);
    }

    public static boolean isRelayPath(String path) {
        if (path == null || !path.startsWith(TOOLS_API_WS_ENDPOINT_PREFIX + "/")) {
            return false;
        }
        String endpoint = StringUtils.stripEnd(path, "/").toLowerCase(Locale.ROOT);
        return endpoint.endsWith(RELAY_ENDPOINT);
    }

    private Disposable scheduleExpiryClose(SecuredWebSocket socket, Instant expiresAt) {
        if (socket.isDebugPath()) {
            log.debug(LOG_PREFIX + "session opened, scheduling JWT expiry close",
                    socket.getSessionId(), socket.getPath(), socket.getSub());
        }
        long secondsUntilExpiration = Duration.between(Instant.now(), expiresAt).getSeconds();
        long effectiveSeconds = secondsUntilExpiration + CLOCK_SKEW_SECONDS;
        return scheduleSessionRemoveJob(socket, effectiveSeconds, CloseReason.JWT_EXPIRY);
    }

    private static String tenantId(ServerWebExchange exchange) {
        return exchange.getRequest().getHeaders().getFirst(TenantRoutingHeaders.TENANT_ID_HEADER);
    }

    private Disposable scheduleSessionRemoveJob(SecuredWebSocket socket, long delaySeconds, CloseReason reason) {
        WebSocketSession session = socket.getSession();
        String sessionId = socket.getSessionId();
        String path = socket.getPath();
        String sub = socket.getSub();
        boolean debugPath = socket.isDebugPath();
        if (debugPath) {
            log.debug(LOG_PREFIX + "scheduling the session-removal job ({}) in {}s",
                    sessionId, path, sub, reason.getLabel(), delaySeconds);
        }
        return Mono.delay(Duration.ofSeconds(delaySeconds))
                .flatMap(_ -> {
                    if (debugPath) {
                        log.debug(LOG_PREFIX + "executing the session-removal job ({})",
                                sessionId, path, sub, reason.getLabel());
                    }
                    return session.close(CloseStatus.NORMAL.withReason(reason.getLabel()))
                            .doOnSuccess(_ -> {
                                if (debugPath) {
                                    log.debug(LOG_PREFIX + "closed by the session-removal job", sessionId, path, sub);
                                }
                            });
                })
                .subscribe(
                        null,
                        ex -> log.error(LOG_PREFIX + "the session-removal job could not close the session",
                                sessionId, path, sub, ex)
                );
    }

    private void processSessionClosedEvent(SecuredWebSocket socket, WebSocketKind kind, Disposable expiry,
                                           ContextView context) {
        socket.getSession().closeStatus()
                .defaultIfEmpty(CloseStatus.NO_CLOSE_FRAME)
                .doOnTerminate(expiry::dispose)
                .flatMap(status -> finishSession(socket, kind, status))
                .contextWrite(context)
                .subscribe(
                        null,
                        ex -> log.warn(LOG_PREFIX + "could not read how the session was closed",
                                socket.getSessionId(), socket.getPath(), socket.getSub(), ex)
                );
    }

    private Mono<Void> finishSession(SecuredWebSocket socket, WebSocketKind kind, CloseStatus status) {
        String path = socket.getPath();
        long lifetimeSec = Duration.between(socket.getCreatedAt(), Instant.now()).getSeconds();
        gatewayTrafficMetrics.webSocketClosed(socket.getSessionId(), path, socket.getSub());
        gatewayTrafficMetrics.recordSessionClosed(toolFromPath(path), kind, status.getCode(), lifetimeSec);
        logSessionClosed(socket, status, lifetimeSec);
        TunnelAudit tunnelAudit = socket.getTunnelAudit();
        return tunnelAudit == null ? Mono.empty() : tunnelAudit.recordEnd(lifetimeSec, endReasonOf(status));
    }

    private static void logSessionClosed(SecuredWebSocket socket, CloseStatus status, long lifetimeSec) {
        String sessionId = socket.getSessionId();
        String path = socket.getPath();
        String sub = socket.getSub();
        log.debug(LOG_PREFIX + "session closed, code={}, reason={}, lifetime={}",
                sessionId, path, sub, status.getCode(), status.getReason(), formatLifetime(lifetimeSec));
        if (socket.isDebugPath()) {
            log.debug(LOG_PREFIX + "cancelled the session-removal job", sessionId, path, sub);
        }
    }

    private static String endReasonOf(CloseStatus status) {
        CloseReason knownReason = REASONS_BY_STATUS.get(status);
        if (knownReason != null) {
            return knownReason.getLabel();
        }
        return StringUtils.defaultIfBlank(status.getReason(), "WebSocket close code " + status.getCode());
    }

    /** Low-cardinality tool label for metrics: meshcentral-server / nats / nats-api / other. */
    public static String toolFromPath(String path) {
        if (path == null) {
            return "unknown";
        }
        String[] p = path.split("/");
        if (path.startsWith(TOOLS_AGENT_WS_ENDPOINT_PREFIX + "/") && p.length > 4) {
            return p[4];   // /ws/tools/agent/{tool}/...
        }
        if (path.startsWith(TOOLS_API_WS_ENDPOINT_PREFIX + "/") && p.length > 3) {
            return p[3];   // /ws/tools/{tool}/...
        }
        if (path.startsWith(NATS_API_WS_ENDPOINT_PATH)) {
            return "nats-api";
        }
        if (path.startsWith(NATS_WS_ENDPOINT_PATH)) {
            return "nats";
        }
        return "other";
    }

    private static String formatLifetime(long totalSeconds) {
        if (totalSeconds < 60) {
            return totalSeconds + " sec";
        }
        long min = totalSeconds / 60;
        long sec = totalSeconds % 60;
        return sec == 0 ? min + " min" : min + " min " + sec + " sec";
    }
}
