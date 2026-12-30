package com.openframe.gateway.config.ws;

import com.openframe.data.document.tool.IntegratedTool;
import com.openframe.gateway.audit.GatewayAudit;
import com.openframe.gateway.audit.GatewayAudit.TunnelAudit;
import com.openframe.gateway.config.ws.nats.session.NatsSubjectFilter;
import com.openframe.gateway.metrics.GatewayTrafficMetrics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import com.openframe.gateway.security.access.MeshCentralDeviceScope;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.reactive.socket.CloseStatus;
import org.springframework.web.reactive.socket.WebSocketHandler;
import org.springframework.web.reactive.socket.WebSocketMessage;
import org.springframework.web.reactive.socket.WebSocketSession;
import org.springframework.web.reactive.socket.server.WebSocketService;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.test.publisher.PublisherProbe;
import reactor.test.scheduler.VirtualTimeScheduler;
import reactor.util.context.Context;
import reactor.util.context.ContextView;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;

import static com.openframe.gateway.config.ws.ToolWebSocketProxyUrlFilter.TOOL_ATTR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WebSocketServiceSecurityDecoratorAuditTest {

    private static final String BROWSER_RELAY_PATH = "/ws/tools/meshcentral-server/meshrelay.ashx";
    private static final String CONTROL_PATH = "/ws/tools/meshcentral-server/control.ashx";
    private static final Duration SESSION_CAP = Duration.ofHours(3);
    private static final IntegratedTool TOOL = new IntegratedTool();
    private static final JsonMapper JSON = new JsonMapper();
    private static final Context REQUEST_CONTEXT = Context.of("sharedDomain", "qa");

    @Mock private WebSocketService defaultWebSocketService;
    @Mock private RequestJwtClaimsReader requestJwtReader;
    @Mock private GatewayTrafficMetrics gatewayTrafficMetrics;
    @Mock private RelayAccessWatcher relayAccessWatcher;
    @Mock private NatsSubjectFilter natsSubjectFilter;
    @Mock private WebSocketSession clientSession;
    @Mock private WebSocketHandler proxyHandler;
    @Mock private GatewayAudit gatewayAudit;
    @Mock private TunnelAudit tunnelAudit;

    private final PublisherProbe<Void> started = PublisherProbe.empty();
    private final MeshControlCommandProperties meshCommands = new MeshControlCommandProperties();
    private WebSocketServiceSecurityDecorator decorator;
    private VirtualTimeScheduler virtualTime;
    private String domainOfTheRecord;

    @BeforeEach
    void setUp() {
        virtualTime = VirtualTimeScheduler.getOrSet();
        RemoteSessionCapProperties sessionCap = new RemoteSessionCapProperties();
        sessionCap.setMaxDurationSeconds(SESSION_CAP.toSeconds());
        decorator = new WebSocketServiceSecurityDecorator(defaultWebSocketService, requestJwtReader,
                gatewayTrafficMetrics, new WebSocketLoggingProperties(), meshCommands, JSON, relayAccessWatcher,
                sessionCap, natsSubjectFilter, gatewayAudit, mock(MeshCentralDeviceScope.class));
    }

    @AfterEach
    void tearDown() {
        VirtualTimeScheduler.reset();
    }

    @Test
    void handleRequest_browserRelayOpened_recordsTheStartOfTheTunnel() {
        // execution
        openTunnel(Mono.never());

        // verifications
        assertThat(started.wasSubscribed()).isTrue();
    }

    @ParameterizedTest
    @CsvSource({
            "1001,                 , closed from the technician's page",
            "1000, Normal closure  , closed from the technician's page",
            "1002,                 , closed by MeshCentral or the device",
            "1005, Empty           , 'connection to the technician lost, or the session was ended'",
            "1006, Abnormal closure, connection to MeshCentral lost",
            "1002, Protocol error  , connection to MeshCentral lost",
            "1000, Bye             , connection to MeshCentral lost"
    })
    void handleRequest_tunnelEndsWithAKnownStatus_recordsWhoEndedIt(int code, String text, String endReason) {
        // setup
        PublisherProbe<Void> ended = tunnelEnds(endReason);

        // execution
        openTunnel(Mono.just(new CloseStatus(code, text)));

        // verifications
        assertThat(ended.wasSubscribed()).isTrue();
    }

    @Test
    void handleRequest_tunnelBreaksOnAProtocolError_recordsTheTextOfTheError() {
        // setup
        PublisherProbe<Void> ended = tunnelEnds("Invalid frame");

        // execution
        openTunnel(Mono.just(CloseStatus.PROTOCOL_ERROR.withReason("Invalid frame")));

        // verifications
        assertThat(ended.wasSubscribed()).isTrue();
    }

    @Test
    void handleRequest_connectionLostWithoutACloseFrame_recordsTheTechnicianAsLost() {
        // setup
        PublisherProbe<Void> ended = tunnelEnds("connection to the technician lost, or the session was ended");

        // execution
        openTunnel(Mono.empty());

        // verifications
        assertThat(ended.wasSubscribed()).isTrue();
    }

    @Test
    void handleRequest_tunnelEnds_recordsTheEndInTheContextOfTheRequest() {
        // setup
        when(tunnelAudit.recordEnd(0, "Signed out")).thenReturn(Mono.deferContextual(this::keepDomain));

        // execution
        openTunnel(Mono.just(new CloseStatus(1000, "Signed out")));

        // verifications
        assertThat(domainOfTheRecord).isEqualTo("qa");
    }

    @Test
    void handleRequest_gatewayClosesTheTunnelAtItsLimit_recordsTheLimitAsTheReason() {
        // setup
        Sinks.One<CloseStatus> closeStatus = Sinks.one();
        PublisherProbe<Void> ended = tunnelEnds("remote session cap");
        CloseStatus sessionCap = CloseStatus.NORMAL.withReason("remote session cap");
        when(clientSession.close(sessionCap))
                .thenReturn(Mono.fromRunnable(() -> closeStatus.tryEmitValue(sessionCap)));
        openTunnel(closeStatus.asMono());

        // execution
        virtualTime.advanceTimeBy(SESSION_CAP);

        // verifications
        assertThat(ended.wasSubscribed()).isTrue();
    }

    @Test
    void handleRequest_browserOpensAnotherToolSocket_recordsTheSession() {
        // setup
        MockServerWebExchange exchange = openedSession("/ws/tools/meshcentral-server/devicefile.ashx", Mono.never());
        when(proxyHandler.handle(clientSession)).thenReturn(Mono.never());
        when(gatewayAudit.recordToolSessionStart(TOOL, exchange.getRequest())).thenReturn(started.mono());

        // execution
        decorator.handleRequest(exchange, proxyHandler).subscribe();

        // verifications
        assertThat(started.wasSubscribed()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            CONTROL_PATH,
            "/ws/tools/fleetmdm-server/api/v1/fleet/results/123/abc/websocket"
    })
    void handleRequest_socketTheDashboardOpensByItself_isNotRecorded(String path) {
        // setup
        MockServerWebExchange exchange = openedSession(path, Mono.just(CloseStatus.NORMAL));
        when(proxyHandler.handle(clientSession)).thenReturn(Mono.never());

        // execution
        decorator.handleRequest(exchange, proxyHandler).subscribe();

        // verifications
        verify(proxyHandler).handle(clientSession);
        verifyNoInteractions(gatewayAudit);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/ws/tools/agent/meshcentral-server/meshrelay.ashx",
            "/ws/nats"
    })
    void handleRequest_socketOfADeviceOrOfNats_isNotRecorded(String path) {
        // setup
        MockServerWebExchange exchange = openedSession(path, Mono.just(CloseStatus.NORMAL));
        when(proxyHandler.handle(clientSession)).thenReturn(Mono.never());

        // execution
        decorator.handleRequest(exchange, proxyHandler).subscribe();

        // verifications
        verify(proxyHandler).handle(clientSession);
        verifyNoInteractions(gatewayAudit);
    }

    @Test
    void handleRequest_commandOnTheControlSocket_isRecordedInTheContextOfTheRequest() {
        // setup
        String command = "{\"action\":\"poweraction\"}";
        DataBuffer payload = DefaultDataBufferFactory.sharedInstance.wrap(command.getBytes(StandardCharsets.UTF_8));
        WebSocketMessage message = new WebSocketMessage(WebSocketMessage.Type.TEXT, payload);
        MockServerWebExchange exchange = openedSession(CONTROL_PATH, Mono.never());
        meshCommands.setEnabled(true);
        when(clientSession.receive()).thenReturn(Flux.just(message));
        when(gatewayAudit.recordMeshCommand(exchange.getRequest(), JSON.readTree(command)))
                .thenReturn(Mono.deferContextual(this::keepDomain));

        // execution
        decorator.handleRequest(exchange, session -> session.receive().then())
                .contextWrite(REQUEST_CONTEXT)
                .subscribe();

        // verifications
        assertThat(domainOfTheRecord).isEqualTo("qa");
    }

    private void openTunnel(Mono<CloseStatus> closeStatus) {
        MockServerWebExchange exchange = openedSession(BROWSER_RELAY_PATH, closeStatus);
        when(proxyHandler.handle(clientSession)).thenReturn(Mono.never());
        when(gatewayAudit.newTunnelAudit(exchange.getRequest())).thenReturn(tunnelAudit);
        when(tunnelAudit.recordStart()).thenReturn(started.mono());
        decorator.handleRequest(exchange, proxyHandler).contextWrite(REQUEST_CONTEXT).subscribe();
    }

    private Mono<Void> keepDomain(ContextView context) {
        domainOfTheRecord = context.get("sharedDomain");
        return Mono.empty();
    }

    private PublisherProbe<Void> tunnelEnds(String endReason) {
        PublisherProbe<Void> ended = PublisherProbe.empty();
        when(tunnelAudit.recordEnd(0, endReason)).thenReturn(ended.mono());
        return ended;
    }

    private MockServerWebExchange openedSession(String path, Mono<CloseStatus> closeStatus) {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get(path));
        exchange.getAttributes().put(TOOL_ATTR, TOOL);
        when(requestJwtReader.getExpiration(exchange)).thenReturn(Instant.now().plus(Duration.ofHours(1)));
        when(clientSession.getId()).thenReturn("session-1");
        when(clientSession.closeStatus()).thenReturn(closeStatus);
        when(defaultWebSocketService.handleRequest(eq(exchange), any(WebSocketHandler.class)))
                .thenAnswer(call -> call.<WebSocketHandler>getArgument(1).handle(clientSession));
        return exchange;
    }
}
