package com.openframe.gateway.config.ws.nats.session;

import com.openframe.gateway.config.ws.nats.NatsSubjectFilterProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.socket.WebSocketSession;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import static com.openframe.gateway.config.ws.WebSocketGatewayConfig.NATS_ROUTE_IDS;
import static org.springframework.cloud.gateway.support.ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR;

/** Installs a receiving-session NATS payload transformer on matched routes that supply one. */
@Component
@RequiredArgsConstructor
public class NatsDeliveryWebSocketDecorator {

    private final ObjectProvider<NatsDeliveryTransformer> transformers;
    private final NatsSubjectFilterProperties properties;

    public Mono<WebSocketSession> decorate(ServerWebExchange exchange, WebSocketSession session) {
        Route route = exchange.getAttribute(GATEWAY_ROUTE_ATTR);
        if (route == null || !NATS_ROUTE_IDS.contains(route.getId())) {
            return Mono.just(session);
        }
        return Mono.defer(() -> Mono.justOrEmpty(transformers.getIfAvailable()))
                .flatMap(transformer -> transformer.bind(exchange))
                .timeout(properties.getValidationTimeout())
                .<WebSocketSession>map(transformer -> new NatsDeliveryWebSocketSessionDecorator(
                        session, transformer, properties.getMaxPayloadBytes(), properties.getValidationTimeout()))
                .onErrorResume(error -> Mono.empty())
                .defaultIfEmpty(session);
    }
}
