package com.openframe.gateway.config.ws.nats.session;

import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/** Optionally transforms the payload of a delivery, scoped to the receiving WebSocket session. */
public interface NatsDeliveryTransformer {

    /** Binds a transformer to this request. Return empty to use an unmodified NATS session. */
    Mono<PayloadTransformer> bind(ServerWebExchange exchange);

    @FunctionalInterface
    interface PayloadTransformer {

        /** Return empty to forward the original delivery unchanged. */
        Mono<byte[]> transform(String subject, byte[] payload);
    }
}
