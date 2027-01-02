package com.openframe.security.web;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.buffer.UnpooledByteBufAllocator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.core.io.buffer.NettyDataBufferFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RequestBodyLimitTest {

    private static final int LARGEST_BODY = 100;
    private static final int PIECE = 30;
    private static final String LIMITED = "/limited/call";
    private static final String ALSO_LIMITED = "/also-limited/v1/call";
    private static final DefaultDataBufferFactory BUFFERS = DefaultDataBufferFactory.sharedInstance;

    @Mock private WebFilterChain chain;

    private final ListAppender<ILoggingEvent> logAppender = new ListAppender<>();
    private final Logger limitLogger = (Logger) LoggerFactory.getLogger(RequestBodyLimit.class);

    private RequestBodyLimit limit;

    @BeforeEach
    void setUp() {
        JsonMapper objectMapper = new JsonMapper();
        List<String> limitedPaths = List.of("/limited/**", "/also-limited/**");
        limit = new RequestBodyLimit(objectMapper, LARGEST_BODY, limitedPaths);
        limitLogger.setLevel(Level.TRACE);
        logAppender.start();
        limitLogger.addAppender(logAppender);
    }

    @AfterEach
    void tearDown() {
        limitLogger.detachAppender(logAppender);
        limitLogger.setLevel(null);
    }

    @ParameterizedTest
    @ValueSource(strings = {LIMITED, ALSO_LIMITED, "/%6cimited/call", "/limited;a=b/call", "/limited"})
    void filter_declaredLengthOverTheLimit_answers413WithoutReadingTheBody(String path) {
        // setup
        AtomicBoolean read = new AtomicBoolean();
        Flux<DataBuffer> body = Flux.<DataBuffer>empty().doOnSubscribe(subscription -> read.set(true));
        nextFilterWouldAnswer();
        MockServerWebExchange exchange = exchangeOf(path, LARGEST_BODY + 1L, body);

        // execution
        limit.filter(exchange, chain).block();

        // verifications
        assertRefused(exchange);
        assertThat(read).isFalse();
        verify(chain, never()).filter(any(ServerWebExchange.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {LIMITED, ALSO_LIMITED})
    void filter_noDeclaredLengthAndBodyOverTheLimit_answers413WithoutPassingItOn(String path) {
        // setup
        nextFilterWouldAnswer();
        String tooLong = "a".repeat(LARGEST_BODY + 1);
        Flux<DataBuffer> inPieces = piecesOf(tooLong);
        MockServerWebExchange exchange = exchangeOf(path, null, inPieces);

        // execution
        limit.filter(exchange, chain).block();

        // verifications
        assertRefused(exchange);
        verify(chain, never()).filter(any(ServerWebExchange.class));
    }

    @Test
    void filter_endlessBodyWithoutADeclaredLength_answers413AndStopsReading() {
        // setup
        nextFilterWouldAnswer();
        AtomicBoolean stopped = new AtomicBoolean();
        Flux<DataBuffer> endless = Flux.<DataBuffer>generate(sink -> {
            DataBuffer piece = bufferOf("a".repeat(PIECE));
            sink.next(piece);
        }).doOnCancel(() -> stopped.set(true));
        MockServerWebExchange exchange = exchangeOf(LIMITED, null, endless);

        // execution
        limit.filter(exchange, chain).block();

        // verifications
        assertRefused(exchange);
        assertThat(stopped).isTrue();
        verify(chain, never()).filter(any(ServerWebExchange.class));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, PIECE + 1, LARGEST_BODY})
    void filter_bodyWithinTheLimit_passedOnUnchanged(int length) {
        // setup
        String sent = "a".repeat(length);
        Flux<DataBuffer> inPieces = piecesOf(sent);
        MockServerWebExchange exchange = exchangeOf(LIMITED, null, inPieces);
        AtomicReference<String> received = receivedByTheNextFilter();

        // execution
        limit.filter(exchange, chain).block();

        // verifications
        assertThat(received).hasValue(sent);
        assertThat(exchange.getResponse().getStatusCode()).isNull();
    }

    @Test
    void filter_declaredLengthOfTheLimit_passedOnUnchanged() {
        // setup
        String sent = "a".repeat(LARGEST_BODY);
        Flux<DataBuffer> inPieces = piecesOf(sent);
        MockServerWebExchange exchange = exchangeOf(LIMITED, (long) LARGEST_BODY, inPieces);
        AtomicReference<String> received = receivedByTheNextFilter();

        // execution
        limit.filter(exchange, chain).block();

        // verifications
        assertThat(received).hasValue(sent);
    }

    @Test
    void filter_noBody_passedOn() {
        // setup
        Flux<DataBuffer> nothing = Flux.empty();
        MockServerWebExchange exchange = exchangeOf(LIMITED, null, nothing);
        AtomicReference<String> received = receivedByTheNextFilter();

        // execution
        limit.filter(exchange, chain).block();

        // verifications
        assertThat(received).hasValue("");
    }

    @Test
    void filter_failureAfterTheBodyWasRead_passedOnAsItIs() {
        // setup
        Flux<DataBuffer> inPieces = piecesOf("{}");
        MockServerWebExchange exchange = exchangeOf(LIMITED, null, inPieces);
        IllegalStateException failure = new IllegalStateException("no answer");
        when(chain.filter(any(ServerWebExchange.class))).thenReturn(Mono.error(failure));

        // execution
        Mono<Void> filtered = Mono.defer(() -> limit.filter(exchange, chain));

        // verifications
        assertThatThrownBy(filtered::block).isSameAs(failure);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/other/call", "/limitedly/call", "/v1/limited/call"})
    void filter_anotherPath_notLimited(String path) {
        // setup
        String sent = "a".repeat(LARGEST_BODY + 1);
        Flux<DataBuffer> inPieces = piecesOf(sent);
        MockServerWebExchange exchange = exchangeOf(path, LARGEST_BODY + 1L, inPieces);
        AtomicReference<String> received = receivedByTheNextFilter();

        // execution
        limit.filter(exchange, chain).block();

        // verifications
        assertThat(received).hasValue(sent);
    }

    @ParameterizedTest
    @CsvSource({"100, 10", "130, 11"})
    void filter_bodyRead_everyBufferHandedOverIsReleased(int length, int buffersHandedOver) {
        // setup
        nextFilterWouldAnswer();
        List<ByteBuf> sent = IntStream.range(0, length / 10)
                .mapToObj(index -> Unpooled.copiedBuffer("a".repeat(10), StandardCharsets.UTF_8))
                .toList();
        NettyDataBufferFactory nettyBuffers = new NettyDataBufferFactory(UnpooledByteBufAllocator.DEFAULT);
        List<ByteBuf> handedOver = new ArrayList<>();
        Flux<DataBuffer> body = Flux.fromIterable(sent).doOnNext(handedOver::add).map(nettyBuffers::wrap);
        MockServerWebExchange exchange = exchangeOf(LIMITED, null, body);

        // execution
        limit.filter(exchange, chain).block();

        // verifications
        assertThat(handedOver)
                .hasSize(buffersHandedOver)
                .extracting(ByteBuf::refCnt)
                .containsOnly(0);
    }

    @Test
    void filter_refused_logsThePathWithoutTheQueryAndTheBody() {
        // setup
        nextFilterWouldAnswer();
        String tooLong = "body-text".repeat(LARGEST_BODY);
        Flux<DataBuffer> inPieces = piecesOf(tooLong);
        MockServerWebExchange exchange = exchangeOf(LIMITED + "?a=query-text", null, inPieces);

        // execution
        limit.filter(exchange, chain).block();

        // verifications
        assertThat(logAppender.list)
                .extracting(ILoggingEvent::getFormattedMessage)
                .singleElement()
                .asString()
                .contains(LIMITED)
                .doesNotContain("query-text", "body-text");
    }

    private void nextFilterWouldAnswer() {
        lenient().when(chain.filter(any(ServerWebExchange.class))).thenReturn(Mono.empty());
    }

    private AtomicReference<String> receivedByTheNextFilter() {
        AtomicReference<String> received = new AtomicReference<>();
        when(chain.filter(any(ServerWebExchange.class))).thenAnswer(call -> {
            ServerWebExchange passedOn = call.getArgument(0);
            Flux<DataBuffer> body = passedOn.getRequest().getBody();
            return DataBufferUtils.join(body)
                    .map(joined -> joined.toString(StandardCharsets.UTF_8))
                    .defaultIfEmpty("")
                    .doOnNext(received::set)
                    .then();
        });
        return received;
    }

    private static void assertRefused(MockServerWebExchange exchange) {
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.CONTENT_TOO_LARGE);
        String answer = exchange.getResponse().getBodyAsString().block();
        assertThat(exchange.getResponse().getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_JSON);
        assertThat(answer).isEqualTo("{\"code\":\"REQUEST_TOO_LARGE\"}");
    }

    private static MockServerWebExchange exchangeOf(String path, Long declaredLength, Flux<DataBuffer> body) {
        URI uri = URI.create(path);
        MockServerHttpRequest.BodyBuilder request = MockServerHttpRequest.method(HttpMethod.POST, uri);
        if (declaredLength != null) {
            request.contentLength(declaredLength);
        }
        MockServerHttpRequest withBody = request.body(body);
        return MockServerWebExchange.from(withBody);
    }

    private static Flux<DataBuffer> piecesOf(String text) {
        int pieces = (text.length() + PIECE - 1) / PIECE;
        return Flux.range(0, pieces)
                .map(index -> text.substring(index * PIECE, Math.min(text.length(), (index + 1) * PIECE)))
                .map(RequestBodyLimitTest::bufferOf);
    }

    private static DataBuffer bufferOf(String text) {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        return BUFFERS.wrap(bytes);
    }
}
