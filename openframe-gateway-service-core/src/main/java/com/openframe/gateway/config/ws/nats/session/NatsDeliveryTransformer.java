package com.openframe.gateway.config.ws.nats.session;

import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Optionally transforms a delivery for the receiving WebSocket session.
 * An empty binding keeps the original session. An empty transformation forwards the original delivery.
 */
public interface NatsDeliveryTransformer {

    Mono<PayloadTransformer> bind(ServerWebExchange exchange);

    @FunctionalInterface
    interface PayloadTransformer {

        Mono<byte[]> transform(String subject, byte[] payload);
    }
}
