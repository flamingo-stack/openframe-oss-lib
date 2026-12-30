package com.openframe.gateway.config.ws;

import com.openframe.gateway.security.access.MeshCentralDeviceGuard;
import com.openframe.gateway.security.access.MeshCentralDeviceScope;
import com.openframe.security.access.AccessMode;
import com.openframe.security.access.CustomerScope;
import com.openframe.gateway.config.ws.nats.session.NatsSubjectFilter;
import com.openframe.gateway.config.ws.nats.session.NatsSubjectFilteringWebSocketSessionDecorator;
import com.openframe.gateway.metrics.GatewayTrafficMetrics;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.server.RequestPath;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.web.reactive.socket.WebSocketHandler;
import org.springframework.web.reactive.socket.WebSocketSession;
import org.springframework.web.reactive.socket.server.WebSocketService;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static com.openframe.gateway.audit.GatewayAuditMocks.gatewayAudit;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Guards the fix for the path-scoping bug: frame logging must be decided on the ORIGINAL gateway
 * request path (available here), not the rewritten upstream URL the {@code WebSocketClient} sees.
 */
class WebSocketServiceSecurityDecoratorTest {

    private static final String MESH_REQUEST_PATH = "/ws/tools/agent/meshcentral-server/agent.ashx";
    private static final String CONTROL_REQUEST_PATH = "/ws/tools/meshcentral-server/control.ashx";
    private static final String RELAY_REQUEST_PATH = "/ws/tools/meshcentral-server/meshrelay.ashx";
    private static final String NATS_REQUEST_PATH = "/ws/nats";

    /** What the authorization left on the exchange for a limited person; none by default. */
    private MeshCentralDeviceGuard deviceGuard;

    @Test
    void wrapsClientSessionForFrameLogging_whenRequestPathMatchesFramePrefix() {
        WebSocketLoggingProperties props = new WebSocketLoggingProperties();
        props.setFramePayloadLoggingEnabled(true);
        props.setFramePathPrefixes(List.of("/ws/tools/agent/meshcentral-server/"));

        WebSocketSession proxied = handleAndCaptureProxiedSession(props, MESH_REQUEST_PATH);

        // The proxy relay must receive the TAPPED client session — proving the wrap decision is made
        // on the request path. (Before the fix it was checked against the upstream URL and never matched.)
        assertThat(proxied).isInstanceOf(LoggingWebSocketSessionDecorator.class);
    }

    @Test
    void doesNotWrapClientSession_whenRequestPathDoesNotMatchFramePrefix() {
        WebSocketLoggingProperties props = new WebSocketLoggingProperties();
        props.setFramePayloadLoggingEnabled(true);
        props.setFramePathPrefixes(List.of("/ws/tools/agent/openframe-rmm/"));

        WebSocketSession proxied = handleAndCaptureProxiedSession(props, MESH_REQUEST_PATH);

        assertThat(proxied).isNotInstanceOf(LoggingWebSocketSessionDecorator.class);
    }

    @Test
    void toolFromPath_extractsLowCardinalityToolLabel() {
        assertThat(WebSocketServiceSecurityDecorator.toolFromPath("/ws/tools/agent/meshcentral-server/agent.ashx")).isEqualTo("meshcentral-server");
        assertThat(WebSocketServiceSecurityDecorator.toolFromPath("/ws/tools/agent/openframe-rmm/natsws")).isEqualTo("openframe-rmm");
        assertThat(WebSocketServiceSecurityDecorator.toolFromPath("/ws/tools/meshcentral-server/meshrelay.ashx")).isEqualTo("meshcentral-server");
        assertThat(WebSocketServiceSecurityDecorator.toolFromPath("/ws/nats-api")).isEqualTo("nats-api");
        assertThat(WebSocketServiceSecurityDecorator.toolFromPath("/ws/nats")).isEqualTo("nats");
        assertThat(WebSocketServiceSecurityDecorator.toolFromPath("/ws/other")).isEqualTo("other");
    }

    @Test
    void wrapsTheControlChannelWithTheCommandFilter_whenTheAllowlistIsOn() {
        WebSocketSession proxied = handleAndCaptureProxiedSession(noFrameLogging(), allowlistOn(), CONTROL_REQUEST_PATH);

        assertThat(proxied).isInstanceOf(MeshControlFilteringWebSocketSessionDecorator.class);
    }

    @Test
    void doesNotWrapTunnelsOrAgentTrafficWithTheCommandFilter() {
        // meshrelay carries the desktop, terminal and file manager; agent.ashx is the agents
        // themselves. Filtering either would break the feature instead of bounding a command.
        assertThat(handleAndCaptureProxiedSession(noFrameLogging(), allowlistOn(), RELAY_REQUEST_PATH))
                .isNotInstanceOf(MeshControlFilteringWebSocketSessionDecorator.class);
        assertThat(handleAndCaptureProxiedSession(noFrameLogging(), allowlistOn(), MESH_REQUEST_PATH))
                .isNotInstanceOf(MeshControlFilteringWebSocketSessionDecorator.class);
    }

    @Test
    void doesNotWrapAnythingWhenTheAllowlistIsOff() {
        assertThat(handleAndCaptureProxiedSession(noFrameLogging(), new MeshControlCommandProperties(), CONTROL_REQUEST_PATH))
                .isNotInstanceOf(MeshControlFilteringWebSocketSessionDecorator.class);
    }

    @Test
    void filtersBeforeLogging_soTheLogRecordsWhatReachesTheTool() {
        WebSocketLoggingProperties logging = new WebSocketLoggingProperties();
        logging.setFramePayloadLoggingEnabled(true);
        logging.setFramePathPrefixes(List.of("/ws/tools/meshcentral-server/"));

        WebSocketSession proxied = handleAndCaptureProxiedSession(logging, allowlistOn(), CONTROL_REQUEST_PATH);

        assertThat(proxied).isInstanceOf(LoggingWebSocketSessionDecorator.class);
    }

    /** A limited person's control channel is kept to their customers' devices, beneath the frame log. */
    @Test
    void wrapsTheControlChannelWithTheDeviceScope_whenTheAuthorizationLeftAGuard() {
        deviceGuard = new MeshCentralDeviceGuard(AccessMode.ENFORCE, CustomerScope.of(Set.of("org-a")), "person-1", null);

        WebSocketSession proxied = handleAndCaptureProxiedSession(noFrameLogging(), allowlistOn(), CONTROL_REQUEST_PATH);

        assertThat(proxied).isInstanceOf(MeshControlDeviceScopeWebSocketSessionDecorator.class);
    }

    @Test
    void doesNotWrapTheControlChannelWithTheDeviceScope_withoutAGuard() {
        WebSocketSession proxied = handleAndCaptureProxiedSession(noFrameLogging(), allowlistOn(), CONTROL_REQUEST_PATH);

        assertThat(proxied).isNotInstanceOf(MeshControlDeviceScopeWebSocketSessionDecorator.class);
    }

    @Test
    void wrapsNatsSessionsWithTheSubjectFilter_whenItIsOn() {
        NatsSubjectFilter natsSubjectFilter = mock(NatsSubjectFilter.class);
        WebSocketSession filtered = mock(WebSocketSession.class);
        when(natsSubjectFilter.isEnabledFor(any(ServerWebExchange.class))).thenReturn(true);
        when(natsSubjectFilter.decorate(any(ServerWebExchange.class), any(WebSocketSession.class), eq(NATS_REQUEST_PATH), any(), any()))
                .thenReturn(filtered);

        WebSocketSession proxied = handleAndCaptureProxiedSession(noFrameLogging(), new MeshControlCommandProperties(),
                natsSubjectFilter, NATS_REQUEST_PATH);

        assertThat(proxied).isSameAs(filtered);
    }

    @Test
    void doesNotWrapNatsSessions_whenTheSubjectFilterIsOff() {
        assertThat(handleAndCaptureProxiedSession(noFrameLogging(), NATS_REQUEST_PATH))
                .isNotInstanceOf(NatsSubjectFilteringWebSocketSessionDecorator.class);
    }

    @Test
    void closesSecuredSession_whenDownstreamSetupThrowsSynchronously() {
        // setup
        WebSocketHandler handler = mock(WebSocketHandler.class);
        when(handler.handle(any(WebSocketSession.class))).thenThrow(new IllegalStateException("Setup failed"));

        // execution
        WebSocketSession session = invokeSecuredHandler(noFrameLogging(), new MeshControlCommandProperties(),
                mock(NatsSubjectFilter.class), NATS_REQUEST_PATH, handler);

        // verifications
        verify(session).close();
    }

    private static WebSocketLoggingProperties noFrameLogging() {
        return new WebSocketLoggingProperties();
    }

    private static MeshControlCommandProperties allowlistOn() {
        MeshControlCommandProperties props = new MeshControlCommandProperties();
        props.setEnabled(true);
        return props;
    }

    private WebSocketSession handleAndCaptureProxiedSession(WebSocketLoggingProperties props, String requestPath) {
        return handleAndCaptureProxiedSession(props, new MeshControlCommandProperties(), requestPath);
    }

    private WebSocketSession handleAndCaptureProxiedSession(WebSocketLoggingProperties props,
                                                            MeshControlCommandProperties meshProps, String requestPath) {
        // NATS subject filtering off: a bare mock answers false to isEnabledFor.
        return handleAndCaptureProxiedSession(props, meshProps, mock(NatsSubjectFilter.class), requestPath);
    }

    private WebSocketSession handleAndCaptureProxiedSession(WebSocketLoggingProperties props,
                                                            MeshControlCommandProperties meshProps,
                                                            NatsSubjectFilter natsSubjectFilter, String requestPath) {
        WebSocketHandler proxyHandler = mock(WebSocketHandler.class);
        ArgumentCaptor<WebSocketSession> proxiedSession = ArgumentCaptor.forClass(WebSocketSession.class);
        when(proxyHandler.handle(proxiedSession.capture())).thenReturn(Mono.empty());
        invokeSecuredHandler(props, meshProps, natsSubjectFilter, requestPath, proxyHandler);
        return proxiedSession.getValue();
    }

    private WebSocketSession invokeSecuredHandler(WebSocketLoggingProperties props, MeshControlCommandProperties meshProps,
                                                  NatsSubjectFilter natsSubjectFilter, String requestPath, WebSocketHandler proxyHandler) {
        WebSocketService defaultService = mock(WebSocketService.class);
        RequestJwtClaimsReader jwtReader = mock(RequestJwtClaimsReader.class);
        GatewayTrafficMetrics metrics = mock(GatewayTrafficMetrics.class);

        // Command filtering off: these cases cover the logging tap, not the allowlist.
        WebSocketServiceSecurityDecorator decorator =
                new WebSocketServiceSecurityDecorator(defaultService, jwtReader, metrics, props,
                        meshProps, new tools.jackson.databind.ObjectMapper(), mock(RelayAccessWatcher.class),
                        new RemoteSessionCapProperties(), natsSubjectFilter, gatewayAudit(),
                        mock(MeshCentralDeviceScope.class));

        ServerWebExchange exchange = exchangeWithPath(requestPath);
        when(exchange.<MeshCentralDeviceGuard>getAttribute(MeshCentralDeviceGuard.ATTRIBUTE)).thenReturn(deviceGuard);
        when(jwtReader.getSubject(exchange)).thenReturn(Optional.of("agent_x"));
        when(jwtReader.getExpiration(exchange)).thenReturn(Instant.now().plusSeconds(3600));

        WebSocketSession clientSession = mock(WebSocketSession.class);
        when(clientSession.getId()).thenReturn("session-1");
        when(clientSession.closeStatus()).thenReturn(Mono.never());
        when(clientSession.close()).thenReturn(Mono.empty());

        // Make the default WebSocketService invoke the security handler with our client session,
        // mirroring how Spring's reactive stack drives the relay.
        when(defaultService.handleRequest(eq(exchange), any(WebSocketHandler.class)))
                .thenAnswer(invocation -> {
                    WebSocketHandler securityHandler = invocation.getArgument(1);
                    return securityHandler.handle(clientSession);
                });

        decorator.handleRequest(exchange, proxyHandler).block();

        return clientSession;
    }

    private static ServerWebExchange exchangeWithPath(String path) {
        ServerWebExchange exchange = mock(ServerWebExchange.class);
        ServerHttpRequest request = mock(ServerHttpRequest.class);
        RequestPath requestPath = mock(RequestPath.class);
        when(requestPath.value()).thenReturn(path);
        when(request.getPath()).thenReturn(requestPath);
        when(request.getHeaders()).thenReturn(new HttpHeaders());
        when(exchange.getRequest()).thenReturn(request);
        return exchange;
    }
}
