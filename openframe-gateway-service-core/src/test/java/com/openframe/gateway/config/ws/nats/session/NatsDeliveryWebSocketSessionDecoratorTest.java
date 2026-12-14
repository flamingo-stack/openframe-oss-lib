package com.openframe.gateway.config.ws.nats.session;

import io.netty.buffer.PooledByteBufAllocator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.reactivestreams.Publisher;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.core.io.buffer.NettyDataBuffer;
import org.springframework.core.io.buffer.NettyDataBufferFactory;
import org.springframework.web.reactive.socket.WebSocketMessage;
import org.springframework.web.reactive.socket.WebSocketSession;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;
import reactor.test.publisher.TestPublisher;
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
import static org.springframework.web.reactive.socket.WebSocketMessage.Type.TEXT;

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
        TestPublisher<WebSocketMessage> followUp = TestPublisher.create();
        Flux<WebSocketMessage> incoming = Flux.concat(
                Flux.just(binary(MARKER.repeat(3)), binary(PING)), followUp.flux());

        // execution
        Mono<Void> relay = decorated.send(incoming).doFinally(ignored -> timer.dispose());

        // verifications
        StepVerifier.create(relay)
                .then(() -> assertThat(sent).isEmpty())
                .then(() -> timer.advanceTimeBy(AUTHORIZATION_TIMEOUT))
                .then(() -> assertThat(sent).containsExactly(MARKER, MARKER, MARKER, PING))
                .then(() -> assertThat(lookups).hasValue(1))
                .then(() -> timer.advanceTimeBy(AUTHORIZATION_TIMEOUT))
                .then(() -> followUp.emit(binary(MARKER)))
                .expectComplete()
                .verify(Duration.ofSeconds(2));
        assertThat(sent).containsExactly(MARKER, MARKER, MARKER, PING, ENRICHED);
        assertThat(lookups).hasValue(2);
    }

    @Test
    void send_emptyFailedAndOversizedTransforms_relaysOriginalsAndStillEnrichesNextDelivery() {
        // setup
        VirtualTimeScheduler timer = VirtualTimeScheduler.create();
        byte[] replacement = "rules".getBytes(UTF_8);
        var results = List.<Mono<byte[]>>of(Mono.empty(), Mono.error(new IllegalStateException("Unavailable")),
                Mono.just("x".repeat(17).getBytes(UTF_8)), Mono.just(replacement)).iterator();
        List<String> sent = new ArrayList<>();
        when(delegate.bufferFactory()).thenReturn(BUFFERS);
        when(delegate.send(any())).thenAnswer(invocation -> recordFrames(invocation.getArgument(0), sent));
        var decorated = new NatsDeliveryWebSocketSessionDecorator(
                delegate, (subject, payload) -> results.next(), 16, AUTHORIZATION_TIMEOUT, timer);

        // execution
        Mono<Void> relay = decorated.send(Flux.just(binary(MARKER.repeat(4)))).doFinally(ignored -> timer.dispose());

        // verifications
        StepVerifier.create(relay).expectComplete().verify(Duration.ofSeconds(2));
        assertThat(sent).containsExactly(MARKER, MARKER, MARKER, ENRICHED);
        assertThat(results.hasNext()).isFalse();
    }

    @Test
    void send_pooledTextAndPing_releasesTheCopiedBufferAndPreservesControlMessage() {
        // setup
        var factory = new NettyDataBufferFactory(PooledByteBufAllocator.DEFAULT);
        var textBuffer = factory.allocateBuffer();
        textBuffer.write(MARKER.getBytes(UTF_8));
        var pingBuffer = factory.allocateBuffer();
        var text = new WebSocketMessage(TEXT, textBuffer);
        var ping = new WebSocketMessage(WebSocketMessage.Type.PING, pingBuffer);
        List<WebSocketMessage.Type> types = new ArrayList<>();
        List<WebSocketMessage> control = new ArrayList<>();
        when(delegate.bufferFactory()).thenReturn(BUFFERS);
        when(delegate.send(any())).thenAnswer(invocation -> recordTypes(invocation.getArgument(0), types, control));
        var timer = VirtualTimeScheduler.create();
        var decorated = new NatsDeliveryWebSocketSessionDecorator(
                delegate, (subject, payload) -> Mono.empty(), 4096, AUTHORIZATION_TIMEOUT, timer);

        // execution
        Mono<Void> relay = decorated.send(Flux.just(text, ping)).doFinally(ignored -> timer.dispose());

        // verifications
        StepVerifier.create(relay).expectComplete().verify(Duration.ofSeconds(2));
        assertThat(textBuffer.getNativeBuffer().refCnt()).isZero();
        assertThat(pingBuffer.getNativeBuffer().refCnt()).isZero();
        assertThat(types).containsExactly(TEXT, WebSocketMessage.Type.PING);
        assertThat(control).singleElement().isSameAs(ping);
    }

    @Test
    void send_cancelledWithPendingMessages_releasesTheConsumedAndDiscardedBuffers() {
        // setup
        var factory = new NettyDataBufferFactory(PooledByteBufAllocator.DEFAULT);
        var first = factory.allocateBuffer().write(MARKER.getBytes(UTF_8));
        var queued = factory.allocateBuffer().write(MARKER.getBytes(UTF_8));
        List<String> sent = new ArrayList<>();
        when(delegate.send(any())).thenAnswer(invocation -> recordFrames(invocation.getArgument(0), sent));
        var timer = VirtualTimeScheduler.create();
        var decorated = new NatsDeliveryWebSocketSessionDecorator(
                delegate, (subject, payload) -> Mono.never(), 4096, AUTHORIZATION_TIMEOUT, timer);

        // execution
        Flux<WebSocketMessage> incoming = Flux.just(new WebSocketMessage(BINARY, first),
                new WebSocketMessage(BINARY, queued)).onBackpressureBuffer();
        var subscription = decorated.send(incoming).doFinally(ignored -> timer.dispose()).subscribe();
        subscription.dispose();

        // verifications
        assertThat(first.getNativeBuffer().refCnt()).isZero();
        assertThat(queued.getNativeBuffer().refCnt()).isZero();
        assertThat(sent).isEmpty();
    }

    private Mono<Void> recordTypes(Publisher<WebSocketMessage> frames, List<WebSocketMessage.Type> types,
                                   List<WebSocketMessage> control) {
        return Flux.from(frames).doOnNext(frame -> recordType(frame, types, control)).then();
    }

    private void recordType(WebSocketMessage frame, List<WebSocketMessage.Type> types, List<WebSocketMessage> control) {
        types.add(frame.getType());
        if (frame.getType() == WebSocketMessage.Type.PING) {
            assertThat(((NettyDataBuffer) frame.getPayload()).getNativeBuffer().refCnt())
                    .isEqualTo(1);
            control.add(frame);
        }
        frame.release();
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
