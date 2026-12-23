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
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.reactive.socket.CloseStatus;
import org.springframework.web.reactive.socket.WebSocketSession;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;
import reactor.util.context.Context;
import reactor.util.context.ContextView;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NatsSubjectFilterListenerWiringTest {

    private static final String NATS_PATH = "/ws/nats";
    private static final String TENANT = "tenant-1";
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
    private NatsClientSessionListener listenerBean;

    private AnnotationConfigApplicationContext applicationContext;
    private ServerWebExchange exchange;
    private NatsClientContext context;

    @BeforeEach
    void setUp() {
        NatsSubjectFilterProperties properties = new NatsSubjectFilterProperties();
        properties.setEnabled(true);
        applicationContext = new AnnotationConfigApplicationContext();
        applicationContext.registerBean(NatsSubjectFilterProperties.class, () -> properties);
        applicationContext.registerBean(NatsClientContextFactory.class, () -> natsClientContextFactory);
        applicationContext.registerBean(NatsControlLineParser.class, NatsControlLineParser::new);
        applicationContext.registerBean(NatsCommandValidationService.class, () -> natsCommandValidationService);
        applicationContext.registerBean(GatewayTrafficMetrics.class, () -> gatewayTrafficMetrics);
        applicationContext.register(NatsSubjectFilter.class);
        exchange = MockServerWebExchange.from(MockServerHttpRequest.get(NATS_PATH));
        context = NatsTestContexts.device();
    }

    @AfterEach
    void closeContext() {
        applicationContext.close();
    }

    @Test
    void refresh_noListenerBeanInTheApplication_filterStartsAndLeavesTheSessionUnwatched() {
        // setup
        applicationContext.refresh();
        NatsSubjectFilter filter = applicationContext.getBean(NatsSubjectFilter.class);
        when(natsClientContextFactory.create(exchange, NATS_PATH, TENANT, REACTOR_CONTEXT)).thenReturn(context);

        // execution
        WebSocketSession decorated = filter.decorate(exchange, session, NATS_PATH, TENANT, REACTOR_CONTEXT);

        // verifications
        assertThat(decorated).isInstanceOf(NatsSubjectFilteringWebSocketSessionDecorator.class);
        verifyNoInteractions(session);
    }

    @Test
    void refresh_listenerBeanInTheApplication_listenerToldAboutAnOpenedConnection() {
        // setup
        applicationContext.registerBean(NatsClientSessionListener.class, () -> listenerBean);
        applicationContext.refresh();
        NatsSubjectFilter filter = applicationContext.getBean(NatsSubjectFilter.class);
        Mono<CloseStatus> stillOpen = Mono.never();
        when(natsClientContextFactory.create(exchange, NATS_PATH, TENANT, REACTOR_CONTEXT)).thenReturn(context);
        when(session.closeStatus()).thenReturn(stillOpen);

        // execution
        filter.decorate(exchange, session, NATS_PATH, TENANT, REACTOR_CONTEXT);

        // verifications
        verify(listenerBean).onOpened(eq(context), any(NatsClientConnection.class));
    }
}
