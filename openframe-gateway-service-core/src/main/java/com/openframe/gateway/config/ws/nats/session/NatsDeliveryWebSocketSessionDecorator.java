package com.openframe.gateway.config.ws.nats.session;

import lombok.extern.slf4j.Slf4j;
import org.reactivestreams.Publisher;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferFactory;
import org.springframework.web.reactive.socket.CloseStatus;
import org.springframework.web.reactive.socket.HandshakeInfo;
import org.springframework.web.reactive.socket.WebSocketMessage;
import org.springframework.web.reactive.socket.WebSocketSession;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Scheduler;

import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;

import static java.util.concurrent.TimeUnit.NANOSECONDS;
import static org.springframework.web.reactive.socket.WebSocketMessage.Type.BINARY;
import static org.springframework.web.reactive.socket.WebSocketMessage.Type.TEXT;

/** Enriches outgoing NATS deliveries in order after the gateway authenticates the WebSocket. */
@Slf4j
final class NatsDeliveryWebSocketSessionDecorator implements WebSocketSession {

    private final WebSocketSession delegate;
    private final NatsDeliveryTransformer.PayloadTransformer transformer;
    private final long maxPayloadBytes;
    private final Duration deliveryTimeout;
    private final Scheduler deliveryTimer;
    private volatile Long retryEnrichmentAtNanos;

    NatsDeliveryWebSocketSessionDecorator(WebSocketSession delegate, NatsDeliveryTransformer.PayloadTransformer transformer,
                                          long maxPayloadBytes, Duration deliveryTimeout, Scheduler deliveryTimer) {
        this.delegate = delegate;
        this.transformer = transformer;
        this.maxPayloadBytes = maxPayloadBytes;
        this.deliveryTimeout = deliveryTimeout;
        this.deliveryTimer = deliveryTimer;
    }

    @Override
    public Mono<Void> send(Publisher<WebSocketMessage> messages) {
        NatsDeliveryFrames frames = new NatsDeliveryFrames(maxPayloadBytes);
        return delegate.send(Flux.from(messages)
                .concatMap(message -> forward(message, frames))
                .doOnDiscard(WebSocketMessage.class, WebSocketMessage::release));
    }

    private Flux<WebSocketMessage> forward(WebSocketMessage message, NatsDeliveryFrames frames) {
        WebSocketMessage.Type type = message.getType();
        boolean hasNatsBytes = type == BINARY || type == TEXT;
        if (!hasNatsBytes) {
            return Flux.just(message);
        }

        byte[] bytes;
        try {
            bytes = new byte[message.getPayload().readableByteCount()];
            message.getPayload().toByteBuffer(ByteBuffer.wrap(bytes));
        } finally {
            message.release();
        }
        return Flux.fromIterable(frames.feed(bytes)).concatMap(frame -> transform(frame)
                .map(payload -> new WebSocketMessage(type, bufferFactory().wrap(payload))));
    }

    private Mono<byte[]> transform(NatsDeliveryFrames.Frame frame) {
        boolean skipEnrichment = frame.subject() == null || isEnrichmentCoolingDown();
        if (skipEnrichment) {
            return Mono.fromSupplier(frame::wireBytes);
        }
        return Mono.defer(() -> transformer.transform(frame.subject(), frame.payload()))
                .timeout(deliveryTimeout, deliveryTimer)
                .map(payload -> frame.replacePayload(payload, maxPayloadBytes))
                .onErrorResume(TimeoutException.class, error -> relayDuringCooldown(frame))
                .doOnError(error -> log.debug("NATS delivery enrichment failed, forwarding original frame ({})",
                        error.getClass().getSimpleName()))
                .onErrorComplete()
                .switchIfEmpty(Mono.fromSupplier(frame::wireBytes));
    }

    private boolean isEnrichmentCoolingDown() {
        Long retryAt = retryEnrichmentAtNanos;
        return retryAt != null && deliveryTimer.now(NANOSECONDS) - retryAt < 0;
    }

    private Mono<byte[]> relayDuringCooldown(NatsDeliveryFrames.Frame frame) {
        retryEnrichmentAtNanos = deliveryTimer.now(NANOSECONDS) + deliveryTimeout.toNanos();
        log.debug("NATS delivery enrichment timed out, forwarding original frames during the cooldown");
        return Mono.fromSupplier(frame::wireBytes);
    }

    @Override
    public Flux<WebSocketMessage> receive() {
        return delegate.receive();
    }

    @Override
    public String getId() {
        return delegate.getId();
    }

    @Override
    public HandshakeInfo getHandshakeInfo() {
        return delegate.getHandshakeInfo();
    }

    @Override
    public DataBufferFactory bufferFactory() {
        return delegate.bufferFactory();
    }

    @Override
    public Map<String, Object> getAttributes() {
        return delegate.getAttributes();
    }

    @Override
    public boolean isOpen() {
        return delegate.isOpen();
    }

    @Override
    public Mono<Void> close() {
        return delegate.close();
    }

    @Override
    public Mono<Void> close(CloseStatus status) {
        return delegate.close(status);
    }

    @Override
    public Mono<CloseStatus> closeStatus() {
        return delegate.closeStatus();
    }

    @Override
    public WebSocketMessage textMessage(String payload) {
        return delegate.textMessage(payload);
    }

    @Override
    public WebSocketMessage binaryMessage(Function<DataBufferFactory, DataBuffer> payloadFactory) {
        return delegate.binaryMessage(payloadFactory);
    }

    @Override
    public WebSocketMessage pingMessage(Function<DataBufferFactory, DataBuffer> payloadFactory) {
        return delegate.pingMessage(payloadFactory);
    }

    @Override
    public WebSocketMessage pongMessage(Function<DataBufferFactory, DataBuffer> payloadFactory) {
        return delegate.pongMessage(payloadFactory);
    }
}
