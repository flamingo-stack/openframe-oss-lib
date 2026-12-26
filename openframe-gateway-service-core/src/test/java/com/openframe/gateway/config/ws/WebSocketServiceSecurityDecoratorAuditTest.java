package com.openframe.gateway.config.ws;

import com.openframe.gateway.audit.GatewayAudit;
import com.openframe.gateway.audit.GatewayAudit.Tunnel;
import com.openframe.gateway.config.ws.nats.session.NatsSubjectFilter;
import com.openframe.gateway.metrics.GatewayTrafficMetrics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.reactive.socket.CloseStatus;
import org.springframework.web.reactive.socket.WebSocketHandler;
import org.springframework.web.reactive.socket.WebSocketSession;
import org.springframework.web.reactive.socket.server.WebSocketService;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.test.publisher.PublisherProbe;
import reactor.test.scheduler.VirtualTimeScheduler;
import reactor.util.context.Context;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WebSocketServiceSecurityDecoratorAuditTest {

    private static final String BROWSER_RELAY_PATH = "/ws/tools/meshcentral-server/meshrelay.ashx";
    private static final Duration SESSION_CAP = Duration.ofHours(3);

    @Mock private WebSocketService defaultWebSocketService;
    @Mock private RequestJwtClaimsReader requestJwtReader;
    @Mock private GatewayTrafficMetrics gatewayTrafficMetrics;
    @Mock private RelayAccessWatcher relayAccessWatcher;
    @Mock private NatsSubjectFilter natsSubjectFilter;
    @Mock private WebSocketSession clientSession;
    @Mock private WebSocketHandler proxyHandler;
    @Mock private GatewayAudit gatewayAudit;
    @Mock private Tunnel tunnel;

    private WebSocketServiceSecurityDecorator decorator;
    private VirtualTimeScheduler virtualTime;
    private String domainOfTheEnd;

    @BeforeEach
    void setUp() {
        virtualTime = VirtualTimeScheduler.getOrSet();
        RemoteSessionCapProperties sessionCap = new RemoteSessionCapProperties();
        sessionCap.setMaxDurationSeconds(SESSION_CAP.toSeconds());
        decorator = new WebSocketServiceSecurityDecorator(defaultWebSocketService, requestJwtReader,
                gatewayTrafficMetrics, new WebSocketLoggingProperties(), new MeshControlCommandProperties(),
                new JsonMapper(), relayAccessWatcher, sessionCap, natsSubjectFilter, gatewayAudit);
    }

    @AfterEach
    void tearDown() {
        VirtualTimeScheduler.reset();
    }

    @Test
    void handleRequest_browserRelayOpened_recordsTheStartOfTheTunnel() {
        // setup
        PublisherProbe<Void> started = PublisherProbe.empty();

        // execution
        openTunnel(Mono.never(), started);

        // verifications
        assertThat(started.wasSubscribed()).isTrue();
    }

    @Test
    void handleRequest_browserClosesTheTunnelWithoutAReason_recordsTheCloseCode() {
        // setup
        PublisherProbe<Void> ended = tunnelEnds("WebSocket close code 1001");

        // execution
        openTunnel(Mono.just(CloseStatus.GOING_AWAY), PublisherProbe.empty());

        // verifications
        assertThat(ended.wasSubscribed()).isTrue();
    }

    @Test
    void handleRequest_connectionLostWithoutACloseFrame_stillRecordsTheEndOfTheTunnel() {
        // setup
        PublisherProbe<Void> ended = tunnelEnds("WebSocket close code 1006");

        // execution
        openTunnel(Mono.empty(), PublisherProbe.empty());

        // verifications
        assertThat(ended.wasSubscribed()).isTrue();
    }

    @Test
    void handleRequest_browserClosesTheTunnelWithAReason_recordsThatReasonInTheContextOfTheRequest() {
        // setup
        when(tunnel.recordEnd(anyLong(), eq("Signed out"))).thenReturn(Mono.deferContextual(
                context -> Mono.fromRunnable(() -> domainOfTheEnd = context.get("sharedDomain"))));

        // execution
        openTunnel(Mono.just(new CloseStatus(1000, "Signed out")), PublisherProbe.empty());

        // verifications
        assertThat(domainOfTheEnd).isEqualTo("qa");
    }

    @Test
    void handleRequest_gatewayClosesTheTunnelAtItsLimit_recordsTheLimitAsTheReason() {
        // setup
        Sinks.One<CloseStatus> closeStatus = Sinks.one();
        PublisherProbe<Void> ended = tunnelEnds("remote session cap");
        when(clientSession.close())
                .thenReturn(Mono.fromRunnable(() -> closeStatus.tryEmitValue(CloseStatus.NORMAL)));
        openTunnel(closeStatus.asMono(), PublisherProbe.empty());

        // execution
        virtualTime.advanceTimeBy(SESSION_CAP);

        // verifications
        assertThat(ended.wasSubscribed()).isTrue();
    }

    @Test
    void handleRequest_browserOpensAnotherToolSocket_recordsTheSession() {
        // setup
        MockServerWebExchange exchange = openedSession("/ws/tools/meshcentral-server/devicefile.ashx", Mono.never());
        PublisherProbe<Void> started = PublisherProbe.empty();
        when(gatewayAudit.recordToolSessionStart(exchange.getRequest())).thenReturn(started.mono());

        // execution
        decorator.handleRequest(exchange, proxyHandler).subscribe();

        // verifications
        assertThat(started.wasSubscribed()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/ws/tools/meshcentral-server/control.ashx",
            "/ws/tools/agent/meshcentral-server/meshrelay.ashx",
            "/ws/nats"
    })
    void handleRequest_socketThatIsNoToolSessionOfAPerson_isNotRecorded(String path) {
        // setup
        MockServerWebExchange exchange = openedSession(path, Mono.just(CloseStatus.NORMAL));

        // execution
        decorator.handleRequest(exchange, proxyHandler).subscribe();

        // verifications
        verify(proxyHandler).handle(clientSession);
        verifyNoInteractions(gatewayAudit);
    }

    private void openTunnel(Mono<CloseStatus> closeStatus, PublisherProbe<Void> started) {
        MockServerWebExchange exchange = openedSession(BROWSER_RELAY_PATH, closeStatus);
        when(gatewayAudit.openTunnel(exchange.getRequest())).thenReturn(tunnel);
        when(tunnel.recordStart()).thenReturn(started.mono());
        decorator.handleRequest(exchange, proxyHandler).contextWrite(Context.of("sharedDomain", "qa")).subscribe();
    }

    private PublisherProbe<Void> tunnelEnds(String endReason) {
        PublisherProbe<Void> ended = PublisherProbe.empty();
        when(tunnel.recordEnd(anyLong(), eq(endReason))).thenReturn(ended.mono());
        return ended;
    }

    private MockServerWebExchange openedSession(String path, Mono<CloseStatus> closeStatus) {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get(path));
        when(requestJwtReader.getExpiration(exchange)).thenReturn(Instant.now().plus(Duration.ofHours(1)));
        when(clientSession.getId()).thenReturn("session-1");
        when(clientSession.closeStatus()).thenReturn(closeStatus);
        when(proxyHandler.handle(clientSession)).thenReturn(Mono.never());
        when(defaultWebSocketService.handleRequest(eq(exchange), any(WebSocketHandler.class)))
                .thenAnswer(call -> call.<WebSocketHandler>getArgument(1).handle(clientSession));
        return exchange;
    }
}
