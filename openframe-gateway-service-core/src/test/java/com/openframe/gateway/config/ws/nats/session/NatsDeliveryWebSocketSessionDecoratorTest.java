package com.openframe.gateway.config.ws.nats.session;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.reactivestreams.Publisher;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.web.reactive.socket.WebSocketMessage;
import org.springframework.web.reactive.socket.WebSocketSession;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;
import reactor.test.scheduler.VirtualTimeScheduler;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.web.reactive.socket.WebSocketMessage.Type.BINARY;

@ExtendWith(MockitoExtension.class)
class NatsDeliveryWebSocketSessionDecoratorTest {

    private static final Duration AUTHORIZATION_TIMEOUT = Duration.ofSeconds(3);
    private static final String MARKER = "MSG chat.dialog.admin-message 1 2\r\nid\r\n";
    private static final String PING = "PING\r\n";
    private static final String ENRICHED = "MSG chat.dialog.admin-message 1 5\r\nrules\r\n";
    private static final DefaultDataBufferFactory BUFFERS = DefaultDataBufferFactory.sharedInstance;

    @Mock
    private WebSocketSession delegate;

    @Test
    void send_enrichmentTimeout_relaysReplayInOrderAndRestoresEnrichmentAfterCooldown() {
        // setup
        VirtualTimeScheduler timer = VirtualTimeScheduler.create();
        AtomicInteger lookups = new AtomicInteger();
        List<String> sent = new ArrayList<>();
        when(delegate.bufferFactory()).thenReturn(BUFFERS);
        when(delegate.send(any())).thenAnswer(invocation -> recordFrames(invocation.getArgument(0), sent));
        NatsDeliveryTransformer.PayloadTransformer transformer = (subject, payload) -> lookups.incrementAndGet() == 1
                ? Mono.never()
                : Mono.just("rules".getBytes(UTF_8));
        NatsDeliveryWebSocketSessionDecorator decorated = new NatsDeliveryWebSocketSessionDecorator(
                delegate, transformer, 4096, AUTHORIZATION_TIMEOUT, timer);
        Flux<WebSocketMessage> incoming = Flux.concat(
                Flux.just(binary(MARKER.repeat(3)), binary(PING)),
                Mono.delay(AUTHORIZATION_TIMEOUT.multipliedBy(3), timer).map(ignored -> binary(MARKER)));

        // execution
        Mono<Void> relay = decorated.send(incoming).doFinally(ignored -> timer.dispose());

        // verifications
        StepVerifier.create(relay)
                .then(() -> assertThat(sent).isEmpty())
                .then(() -> timer.advanceTimeBy(AUTHORIZATION_TIMEOUT))
                .then(() -> assertThat(sent).containsExactly(MARKER, MARKER, MARKER, PING))
                .then(() -> assertThat(lookups).hasValue(1))
                .then(() -> timer.advanceTimeBy(AUTHORIZATION_TIMEOUT.multipliedBy(3)))
                .expectComplete()
                .verify(Duration.ofSeconds(2));
        assertThat(sent).containsExactly(MARKER, MARKER, MARKER, PING, ENRICHED);
        assertThat(lookups).hasValue(2);
    }

    private WebSocketMessage binary(String value) {
        return new WebSocketMessage(BINARY, BUFFERS.wrap(value.getBytes(UTF_8)));
    }

    private Mono<Void> recordFrames(Publisher<WebSocketMessage> frames, List<String> sent) {
        return Flux.from(frames).doOnNext(frame -> {
            sent.add(frame.getPayloadAsText());
            frame.release();
        }).then();
    }
}
