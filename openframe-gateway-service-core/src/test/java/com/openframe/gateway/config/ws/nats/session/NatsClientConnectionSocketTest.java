package com.openframe.gateway.config.ws.nats.session;

import com.openframe.gateway.config.ws.nats.NatsClientContext;
import com.openframe.gateway.config.ws.nats.NatsClientContextFactory;
import com.openframe.gateway.config.ws.nats.NatsSubjectFilterProperties;
import com.openframe.gateway.config.ws.nats.NatsTestContexts;
import com.openframe.gateway.config.ws.nats.protocol.NatsControlLineParser;
import com.openframe.gateway.config.ws.nats.validation.NatsCommandValidationService;
import com.openframe.gateway.metrics.GatewayTrafficMetrics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.reactivestreams.Publisher;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.cloud.gateway.filter.WebsocketRoutingFilter;
import org.springframework.cloud.gateway.filter.headers.HttpHeadersFilter;
import org.springframework.core.ResolvableType;
import org.springframework.http.server.reactive.HttpHandler;
import org.springframework.http.server.reactive.ReactorHttpHandlerAdapter;
import org.springframework.web.reactive.socket.CloseStatus;
import org.springframework.web.reactive.socket.WebSocketHandler;
import org.springframework.web.reactive.socket.WebSocketSession;
import org.springframework.web.reactive.socket.client.ReactorNettyWebSocketClient;
import org.springframework.web.reactive.socket.server.WebSocketService;
import org.springframework.web.reactive.socket.server.support.HandshakeWebSocketService;
import org.springframework.web.reactive.socket.server.upgrade.ReactorNettyRequestUpgradeStrategy;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.adapter.WebHttpHandlerBuilder;
import reactor.core.Disposable;
import reactor.core.publisher.Mono;
import reactor.netty.DisposableServer;
import reactor.netty.http.server.HttpServer;
import reactor.netty.http.websocket.WebsocketInbound;
import reactor.netty.http.websocket.WebsocketOutbound;
import reactor.util.context.Context;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.cloud.gateway.support.ServerWebExchangeUtils.GATEWAY_REQUEST_URL_ATTR;

@ExtendWith(MockitoExtension.class)
class NatsClientConnectionSocketTest {

    private static final String NATS_PATH = "/ws/nats";
    private static final String TENANT = "tenant-1";
    private static final String LOCALHOST = "127.0.0.1";
    private static final long WAIT_SECONDS = 5;
    private static final Duration WAIT = Duration.ofSeconds(WAIT_SECONDS);

    @Mock
    private NatsClientContextFactory natsClientContextFactory;
    @Mock
    private NatsCommandValidationService natsCommandValidationService;
    @Mock
    private GatewayTrafficMetrics gatewayTrafficMetrics;

    private final CompletableFuture<NatsClientConnection> openedConnection = new CompletableFuture<>();
    private final CompletableFuture<NatsClientConnection> closedConnection = new CompletableFuture<>();
    private final CompletableFuture<Boolean> natsSideReleased = new CompletableFuture<>();
    private final CompletableFuture<CloseStatus> closeSeenByTheClient = new CompletableFuture<>();
    private final CompletableFuture<WebSocketSession> clientSession = new CompletableFuture<>();
    private DisposableServer natsServer;
    private DisposableServer gateway;
    private Disposable client;
    private NatsSubjectFilter natsSubjectFilter;
    private WebsocketRoutingFilter websocketRoutingFilter;

    @BeforeEach
    void setUp() {
        NatsSubjectFilterProperties properties = new NatsSubjectFilterProperties();
        properties.setEnabled(true);
        NatsClientSessionListener recordingListener = new RecordingListener();
        natsSubjectFilter = new NatsSubjectFilter(properties, natsClientContextFactory, new NatsControlLineParser(),
                natsCommandValidationService, gatewayTrafficMetrics, List.of(recordingListener));
        natsServer = HttpServer.create().host(LOCALHOST).port(0)
                .handle((request, response) -> response.sendWebsocket(this::holdNatsSide))
                .bindNow();
        ResolvableType headersFiltersType = ResolvableType.forClassWithGenerics(List.class, HttpHeadersFilter.class);
        ObjectProvider<List<HttpHeadersFilter>> noHeadersFilters = new DefaultListableBeanFactory().getBeanProvider(headersFiltersType);
        websocketRoutingFilter = new WebsocketRoutingFilter(new ReactorNettyWebSocketClient(), this::upgradeWithTheSubjectFilter,
                noHeadersFilters);
        HttpHandler httpHandler = WebHttpHandlerBuilder.webHandler(this::routeToNats).build();
        ReactorHttpHandlerAdapter adapter = new ReactorHttpHandlerAdapter(httpHandler);
        gateway = HttpServer.create().host(LOCALHOST).port(0).handle(adapter).bindNow();
    }

    @AfterEach
    void tearDown() {
        client.dispose();
        gateway.disposeNow();
        natsServer.disposeNow();
    }

    @Test
    void close_openChatConnection_clientGetsANormalClose() throws Exception {
        // setup
        stubIdentifiedDevice();
        connectClient();
        NatsClientConnection connection = openedConnection.get(WAIT_SECONDS, TimeUnit.SECONDS);

        // execution
        connection.close();

        // verifications
        CloseStatus seen = closeSeenByTheClient.get(WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(seen.getCode()).isEqualTo(CloseStatus.NORMAL.getCode());
    }

    @Test
    void close_openChatConnection_natsSideReleasedAndTheListenersToldItClosed() throws Exception {
        // setup
        stubIdentifiedDevice();
        connectClient();
        NatsClientConnection connection = openedConnection.get(WAIT_SECONDS, TimeUnit.SECONDS);

        // execution
        connection.close();

        // verifications
        Boolean released = natsSideReleased.get(WAIT_SECONDS, TimeUnit.SECONDS);
        NatsClientConnection closed = closedConnection.get(WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(released).isTrue();
        assertThat(closed).isSameAs(connection);
    }

    @Test
    void clientCloses_openChatConnection_natsSideReleasedAndTheListenersToldItClosedTheSameWay() throws Exception {
        // setup
        stubIdentifiedDevice();
        connectClient();
        NatsClientConnection connection = openedConnection.get(WAIT_SECONDS, TimeUnit.SECONDS);
        WebSocketSession session = clientSession.get(WAIT_SECONDS, TimeUnit.SECONDS);

        // execution
        session.close(CloseStatus.NORMAL).block(WAIT);

        // verifications
        Boolean released = natsSideReleased.get(WAIT_SECONDS, TimeUnit.SECONDS);
        NatsClientConnection closed = closedConnection.get(WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(released).isTrue();
        assertThat(closed).isSameAs(connection);
    }

    private void stubIdentifiedDevice() {
        NatsClientContext context = NatsTestContexts.device();
        when(natsClientContextFactory.create(any(ServerWebExchange.class), eq(NATS_PATH), eq(TENANT), any()))
                .thenReturn(context);
    }

    private void connectClient() {
        URI gatewayUrl = URI.create("ws://" + LOCALHOST + ":" + gateway.port() + NATS_PATH);
        client = new ReactorNettyWebSocketClient().execute(gatewayUrl, this::holdClientSide).subscribe();
    }

    private Mono<Void> holdClientSide(WebSocketSession session) {
        clientSession.complete(session);
        session.closeStatus().subscribe(closeSeenByTheClient::complete);
        return session.receive().then();
    }

    private Publisher<Void> holdNatsSide(WebsocketInbound inbound, WebsocketOutbound outbound) {
        inbound.withConnection(connection -> connection.onDispose(() -> natsSideReleased.complete(true)));
        return inbound.receive().then();
    }

    private Mono<Void> routeToNats(ServerWebExchange exchange) {
        URI natsUrl = URI.create("ws://" + LOCALHOST + ":" + natsServer.port() + "/");
        exchange.getAttributes().put(GATEWAY_REQUEST_URL_ATTR, natsUrl);
        return websocketRoutingFilter.filter(exchange, routed -> Mono.empty());
    }

    private Mono<Void> upgradeWithTheSubjectFilter(ServerWebExchange exchange, WebSocketHandler proxyHandler) {
        WebSocketService handshake = new HandshakeWebSocketService(new ReactorNettyRequestUpgradeStrategy());
        return handshake.handleRequest(exchange, session -> proxyHandler.handle(
                natsSubjectFilter.decorate(exchange, session, NATS_PATH, TENANT, Context.empty())));
    }

    private final class RecordingListener implements NatsClientSessionListener {

        @Override
        public void onOpened(NatsClientContext context, NatsClientConnection connection) {
            openedConnection.complete(connection);
        }

        @Override
        public void onClosed(NatsClientContext context, NatsClientConnection connection) {
            closedConnection.complete(connection);
        }
    }
}
