package com.openframe.gateway.config.ws.nats.session;

import com.openframe.gateway.config.ws.nats.NatsClientContext;
import com.openframe.gateway.config.ws.nats.NatsClientContextFactory;
import com.openframe.gateway.config.ws.nats.NatsSubjectFilterProperties;
import com.openframe.gateway.config.ws.nats.NatsTestContexts;
import com.openframe.gateway.config.ws.nats.protocol.NatsControlLineParser;
import com.openframe.gateway.config.ws.nats.validation.NatsCommandValidationService;
import com.openframe.gateway.metrics.GatewayTrafficMetrics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.reactive.socket.CloseStatus;
import org.springframework.web.reactive.socket.WebSocketSession;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.test.publisher.PublisherProbe;
import reactor.util.context.Context;
import reactor.util.context.ContextView;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NatsSubjectFilterSessionListenerTest {

    private static final String NATS_PATH = "/ws/nats";
    private static final String TENANT = "tenant-1";
    private static final String SESSION_ID = "ws-session-1";
    private static final ContextView REACTOR_CONTEXT = Context.empty();

    @Mock
    private NatsClientContextFactory natsClientContextFactory;
    @Mock
    private NatsCommandValidationService natsCommandValidationService;
    @Mock
    private GatewayTrafficMetrics gatewayTrafficMetrics;
    @Mock
    private WebSocketSession session;
    @Mock
    private NatsClientSessionListener firstListener;
    @Mock
    private NatsClientSessionListener secondListener;

    @Captor
    private ArgumentCaptor<NatsClientConnection> openedConnectionCaptor;
    @Captor
    private ArgumentCaptor<NatsClientConnection> closedConnectionCaptor;

    private NatsSubjectFilterProperties properties;
    private ServerWebExchange exchange;
    private NatsClientContext context;
    private Sinks.One<CloseStatus> closeStatus;

    @BeforeEach
    void setUp() {
        properties = new NatsSubjectFilterProperties();
        properties.setEnabled(true);
        exchange = MockServerWebExchange.from(MockServerHttpRequest.get(NATS_PATH));
        context = NatsTestContexts.device();
        closeStatus = Sinks.one();
    }

    @Test
    void decorate_identifiedClientAndListeners_everyListenerToldTheConnectionOpenedInTheirOrder() {
        // setup
        NatsSubjectFilter filter = filterWith(List.of(firstListener, secondListener));
        stubIdentifiedOpenSession();

        // execution
        filter.decorate(exchange, session, NATS_PATH, TENANT, REACTOR_CONTEXT);

        // verifications
        InOrder inOrder = inOrder(firstListener, secondListener);
        inOrder.verify(firstListener).onOpened(eq(context), any(NatsClientConnection.class));
        inOrder.verify(secondListener).onOpened(eq(context), any(NatsClientConnection.class));
    }

    @Test
    void decorate_identifiedClientAndAListener_stillReturnsTheFilteringSession() {
        // setup
        NatsSubjectFilter filter = filterWith(List.of(firstListener));
        stubIdentifiedOpenSession();

        // execution
        WebSocketSession decorated = filter.decorate(exchange, session, NATS_PATH, TENANT, REACTOR_CONTEXT);

        // verifications
        assertThat(decorated).isInstanceOf(NatsSubjectFilteringWebSocketSessionDecorator.class);
        verify(firstListener).onOpened(eq(context), any(NatsClientConnection.class));
    }

    @Test
    void decorate_sessionStillOpen_noListenerToldItClosed() {
        // setup
        NatsSubjectFilter filter = filterWith(List.of(firstListener));
        stubIdentifiedOpenSession();

        // execution
        filter.decorate(exchange, session, NATS_PATH, TENANT, REACTOR_CONTEXT);

        // verifications
        verify(firstListener).onOpened(eq(context), any(NatsClientConnection.class));
        verify(firstListener, never()).onClosed(eq(context), any(NatsClientConnection.class));
    }

    @Test
    void decorate_sessionClosesWithAStatus_everyListenerToldOnceWithTheConnectionItOpenedWith() {
        // setup
        NatsSubjectFilter filter = filterWith(List.of(firstListener, secondListener));
        stubIdentifiedOpenSession();
        filter.decorate(exchange, session, NATS_PATH, TENANT, REACTOR_CONTEXT);

        // execution
        closeStatus.tryEmitValue(CloseStatus.NORMAL);

        // verifications
        verify(firstListener).onOpened(eq(context), openedConnectionCaptor.capture());
        verify(firstListener).onClosed(eq(context), closedConnectionCaptor.capture());
        verify(secondListener).onClosed(eq(context), any(NatsClientConnection.class));
        assertThat(closedConnectionCaptor.getValue()).isSameAs(openedConnectionCaptor.getValue());
    }

    @Test
    void decorate_sessionEndsWithoutACloseStatus_listenerToldItClosed() {
        // setup
        NatsSubjectFilter filter = filterWith(List.of(firstListener));
        stubIdentifiedOpenSession();
        filter.decorate(exchange, session, NATS_PATH, TENANT, REACTOR_CONTEXT);

        // execution
        closeStatus.tryEmitEmpty();

        // verifications
        verify(firstListener).onClosed(eq(context), any(NatsClientConnection.class));
    }

    @Test
    void decorate_closeStatusFails_listenerToldItClosed() {
        // setup
        NatsSubjectFilter filter = filterWith(List.of(firstListener));
        stubIdentifiedOpenSession();
        filter.decorate(exchange, session, NATS_PATH, TENANT, REACTOR_CONTEXT);

        // execution
        closeStatus.tryEmitError(new IllegalStateException("connection reset"));

        // verifications
        verify(firstListener).onClosed(eq(context), any(NatsClientConnection.class));
    }

    @Test
    void decorate_firstListenerFailsOnOpen_connectionKeptAndTheNextListenerStillTold() {
        // setup
        NatsSubjectFilter filter = filterWith(List.of(firstListener, secondListener));
        stubIdentifiedOpenSession();
        doThrow(new IllegalStateException("registry is broken"))
                .when(firstListener).onOpened(eq(context), any(NatsClientConnection.class));

        // execution
        WebSocketSession decorated = filter.decorate(exchange, session, NATS_PATH, TENANT, REACTOR_CONTEXT);

        // verifications
        assertThat(decorated).isInstanceOf(NatsSubjectFilteringWebSocketSessionDecorator.class);
        verify(secondListener).onOpened(eq(context), any(NatsClientConnection.class));
        verify(session, never()).close(any(CloseStatus.class));
    }

    @Test
    void decorate_firstListenerFailsOnClose_theNextListenerStillTold() {
        // setup
        NatsSubjectFilter filter = filterWith(List.of(firstListener, secondListener));
        stubIdentifiedOpenSession();
        doThrow(new IllegalStateException("registry is broken"))
                .when(firstListener).onClosed(eq(context), any(NatsClientConnection.class));
        filter.decorate(exchange, session, NATS_PATH, TENANT, REACTOR_CONTEXT);

        // execution
        closeStatus.tryEmitValue(CloseStatus.GOING_AWAY);

        // verifications
        verify(secondListener).onClosed(eq(context), any(NatsClientConnection.class));
    }

    @Test
    void decorate_listenerClosesItsConnection_clientSessionClosedNormally() {
        // setup
        NatsSubjectFilter filter = filterWith(List.of(firstListener));
        stubIdentifiedOpenSession();
        PublisherProbe<Void> closing = PublisherProbe.empty();
        when(session.close(CloseStatus.NORMAL)).thenReturn(closing.mono());
        filter.decorate(exchange, session, NATS_PATH, TENANT, REACTOR_CONTEXT);
        verify(firstListener).onOpened(eq(context), openedConnectionCaptor.capture());

        // execution
        openedConnectionCaptor.getValue().close();

        // verifications
        verify(session).close(CloseStatus.NORMAL);
        closing.assertWasSubscribed();
    }

    @Test
    void decorate_closingTheConnectionFails_failureKeptAwayFromTheCaller() {
        // setup
        NatsSubjectFilter filter = filterWith(List.of(firstListener));
        stubIdentifiedOpenSession();
        when(session.getId()).thenReturn(SESSION_ID);
        when(session.close(CloseStatus.NORMAL)).thenReturn(Mono.error(new IllegalStateException("already closed")));
        filter.decorate(exchange, session, NATS_PATH, TENANT, REACTOR_CONTEXT);
        verify(firstListener).onOpened(eq(context), openedConnectionCaptor.capture());
        NatsClientConnection connection = openedConnectionCaptor.getValue();

        // execution
        // verifications
        assertThatCode(connection::close).doesNotThrowAnyException();
    }

    @Test
    void decorate_listenerAsksForTheConnectionId_idOfTheWebSocketSession() {
        // setup
        NatsSubjectFilter filter = filterWith(List.of(firstListener));
        stubIdentifiedOpenSession();
        when(session.getId()).thenReturn(SESSION_ID);
        filter.decorate(exchange, session, NATS_PATH, TENANT, REACTOR_CONTEXT);
        verify(firstListener).onOpened(eq(context), openedConnectionCaptor.capture());

        // execution
        String id = openedConnectionCaptor.getValue().getId();

        // verifications
        assertThat(id).isEqualTo(SESSION_ID);
    }

    @Test
    void decorate_noListeners_sessionCloseStatusNeverWatched() {
        // setup
        NatsSubjectFilter filter = filterWith(List.of());
        when(natsClientContextFactory.create(exchange, NATS_PATH, TENANT, REACTOR_CONTEXT)).thenReturn(context);

        // execution
        WebSocketSession decorated = filter.decorate(exchange, session, NATS_PATH, TENANT, REACTOR_CONTEXT);

        // verifications
        assertThat(decorated).isInstanceOf(NatsSubjectFilteringWebSocketSessionDecorator.class);
        verifyNoInteractions(session);
    }

    @Test
    void decorate_clientWithoutAnIdentity_noListenerTold() {
        // setup
        NatsSubjectFilter filter = filterWith(List.of(firstListener));
        when(natsClientContextFactory.create(exchange, NATS_PATH, TENANT, REACTOR_CONTEXT))
                .thenThrow(new IllegalStateException("AGENT token carries no machine_id"));

        // execution
        filter.decorate(exchange, session, NATS_PATH, TENANT, REACTOR_CONTEXT);

        // verifications
        verifyNoInteractions(firstListener);
    }

    private NatsSubjectFilter filterWith(List<NatsClientSessionListener> listeners) {
        return new NatsSubjectFilter(properties, natsClientContextFactory, new NatsControlLineParser(),
                natsCommandValidationService, gatewayTrafficMetrics, listeners);
    }

    private void stubIdentifiedOpenSession() {
        when(natsClientContextFactory.create(exchange, NATS_PATH, TENANT, REACTOR_CONTEXT)).thenReturn(context);
        when(session.closeStatus()).thenReturn(closeStatus.asMono());
    }
}
