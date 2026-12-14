package com.openframe.gateway.config.ws.nats.session;

import com.openframe.gateway.config.ws.nats.NatsSubjectFilterProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.reactive.socket.WebSocketSession;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.net.URI;
import java.time.Duration;

import static com.openframe.gateway.config.ws.WebSocketGatewayConfig.NATS_API_WS_ROUTE_ID;
import static com.openframe.gateway.config.ws.WebSocketGatewayConfig.NATS_WS_ROUTE_ID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.cloud.gateway.support.ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR;

@ExtendWith(MockitoExtension.class)
class NatsDeliveryWebSocketDecoratorTest {

    private static final URI ROUTE_URI = URI.create("ws://nats.example.test:8080");
    private static final Duration BIND_TIMEOUT = Duration.ofSeconds(3);
    private static final Duration VERIFY_TIMEOUT = Duration.ofSeconds(2);

    @Mock
    private ObjectProvider<NatsDeliveryTransformer> transformers;
    @Mock
    private NatsDeliveryTransformer transformer;
    @Mock
    private WebSocketSession session;

    private NatsDeliveryWebSocketDecorator decorator;

    @BeforeEach
    void setUp() {
        var properties = new NatsSubjectFilterProperties();
        properties.setValidationTimeout(BIND_TIMEOUT);
        decorator = new NatsDeliveryWebSocketDecorator(transformers, properties);
    }

    @ParameterizedTest
    @ValueSource(strings = {NATS_WS_ROUTE_ID, NATS_API_WS_ROUTE_ID})
    void decorate_matchedNatsRoute_wrapsTheSession(String routeId) {
        // setup
        ServerWebExchange exchange = exchangeRoutedBy(routeId);
        when(transformers.getIfAvailable()).thenReturn(transformer);
        when(transformer.bind(exchange)).thenReturn(Mono.just((subject, payload) -> Mono.empty()));

        // execution
        Mono<WebSocketSession> decorated = decorator.decorate(exchange, session);

        // verifications
        StepVerifier.create(decorated)
                .assertNext(result -> assertThat(result).isInstanceOf(NatsDeliveryWebSocketSessionDecorator.class))
                .expectComplete()
                .verify(VERIFY_TIMEOUT);
    }

    @Test
    void decorate_nonNatsRoute_skipsTransformerDiscovery() {
        // setup
        ServerWebExchange exchange = exchangeRoutedBy("api_gateway_websocket_route");

        // execution
        Mono<WebSocketSession> decorated = decorator.decorate(exchange, session);

        // verifications
        StepVerifier.create(decorated).expectNext(session).expectComplete().verify(VERIFY_TIMEOUT);
        verifyNoInteractions(transformers, transformer);
    }

    @Test
    void decorate_noTransformer_returnsOriginalSession() {
        // setup
        ServerWebExchange exchange = exchangeRoutedBy(NATS_WS_ROUTE_ID);

        // execution
        Mono<WebSocketSession> decorated = decorator.decorate(exchange, session);

        // verifications
        StepVerifier.create(decorated).expectNext(session).expectComplete().verify(VERIFY_TIMEOUT);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void decorate_bindingEmptyOrFailed_returnsOriginalSession(boolean failure) {
        // setup
        ServerWebExchange exchange = exchangeRoutedBy(NATS_WS_ROUTE_ID);
        Mono<NatsDeliveryTransformer.PayloadTransformer> binding = failure
                ? Mono.error(new IllegalStateException("Binding unavailable")) : Mono.empty();
        when(transformers.getIfAvailable()).thenReturn(transformer);
        when(transformer.bind(exchange)).thenReturn(binding);

        // execution
        Mono<WebSocketSession> decorated = decorator.decorate(exchange, session);

        // verifications
        StepVerifier.create(decorated).expectNext(session).expectComplete().verify(VERIFY_TIMEOUT);
    }

    @Test
    void decorate_bindingDoesNotComplete_returnsOriginalSessionAfterTimeout() {
        // setup
        ServerWebExchange exchange = exchangeRoutedBy(NATS_WS_ROUTE_ID);
        when(transformers.getIfAvailable()).thenReturn(transformer);
        when(transformer.bind(exchange)).thenReturn(Mono.never());

        // execution
        var verification = StepVerifier.withVirtualTime(() -> decorator.decorate(exchange, session));

        // verifications
        verification.expectSubscription()
                .expectNoEvent(BIND_TIMEOUT.minusMillis(1))
                .thenAwait(Duration.ofMillis(1))
                .expectNext(session)
                .expectComplete()
                .verify(VERIFY_TIMEOUT);
    }

    private ServerWebExchange exchangeRoutedBy(String routeId) {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/ws/nats").build());
        var route = Route.async().id(routeId).uri(ROUTE_URI).predicate(request -> true).build();
        exchange.getAttributes().put(GATEWAY_ROUTE_ATTR, route);
        return exchange;
    }
}
