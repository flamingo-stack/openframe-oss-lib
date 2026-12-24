package com.openframe.gateway.config.ws.nats.session;

import com.openframe.gateway.config.ws.RequestJwtClaimsReader;
import com.openframe.gateway.config.ws.nats.NatsClientContext;
import com.openframe.gateway.config.ws.nats.NatsClientContextFactory;
import com.openframe.gateway.config.ws.nats.NatsSubjectFilterProperties;
import com.openframe.gateway.config.ws.nats.jetstream.ConsumerCreateRequestParser;
import com.openframe.gateway.config.ws.nats.jetstream.JetStreamApiSubjectParser;
import com.openframe.gateway.config.ws.nats.jetstream.SubjectPolicyConsumerAuthorizer;
import com.openframe.gateway.config.ws.nats.policy.NatsSubjectPolicyFactory;
import com.openframe.gateway.config.ws.nats.protocol.NatsCommandAssembler;
import com.openframe.gateway.config.ws.nats.protocol.NatsConnectOptionsParser;
import com.openframe.gateway.config.ws.nats.protocol.NatsControlLineParser;
import com.openframe.gateway.config.ws.nats.validation.ConnectCredentialsValidator;
import com.openframe.gateway.config.ws.nats.validation.JetStreamConsumerAccessValidator;
import com.openframe.gateway.config.ws.nats.validation.JetStreamConsumerCreateValidator;
import com.openframe.gateway.config.ws.nats.validation.NatsCommandValidationService;
import com.openframe.gateway.config.ws.nats.validation.NatsCommandValidator;
import com.openframe.gateway.config.ws.nats.validation.PublishSubjectValidator;
import com.openframe.gateway.config.ws.nats.validation.SubscribeSubjectValidator;
import com.openframe.gateway.metrics.GatewayTrafficMetrics;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.reactivestreams.Publisher;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.reactive.socket.WebSocketMessage;
import org.springframework.web.reactive.socket.WebSocketSession;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;
import reactor.util.context.Context;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Testcontainers
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class NatsConsumerCreateThroughTheFilterIT {

    private static final String STREAM = "MACHINE_EVENTS";
    private static final String OWN_MESSAGE = "text of machine m-1";
    private static final String OTHER_MESSAGE = "text of machine m-2";
    private static final String PATH = "/ws/nats";
    private static final String TENANT_ID = "tenant-1";
    private static final int NATS_PORT = 4222;
    private static final int READ_TIMEOUT_MILLIS = 200;
    private static final Duration ANSWER_TIMEOUT = Duration.ofSeconds(10);

    @Container
    static final GenericContainer<?> NATS = new GenericContainer<>("nats:2.10-alpine")
            .withExposedPorts(NATS_PORT)
            .withCommand("-js")
            .waitingFor(Wait.forLogMessage(".*Server is ready.*", 1));

    private final StringBuffer toClient = new StringBuffer();
    private final Sinks.Many<WebSocketMessage> fromClient = Sinks.many().unicast().onBackpressureBuffer();
    private final DefaultDataBufferFactory buffers = new DefaultDataBufferFactory();
    private Socket nats;
    private Disposable relay;
    private Disposable errors;

    @BeforeEach
    void setUp() throws IOException {
        nats = new Socket(NATS.getHost(), NATS.getMappedPort(NATS_PORT));
        nats.setSoTimeout(READ_TIMEOUT_MILLIS);
        prepareStream();
        WebSocketSession filtered = filterInFrontOfNats(clientSession());
        relay = filtered.receive().subscribe(this::writeToNats);
        errors = filtered.send(Flux.never()).subscribe();
    }

    @AfterEach
    void tearDown() throws IOException {
        relay.dispose();
        errors.dispose();
        nats.close();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "\"config\":{%s,\"filter_subject\":\"machine.m-1.event\",\"FILTER_SUBJECT\":\"machine.m-2.event\"}",
            "\"config\":{%s,\"filter_subject\":\"machine.m-1.event\",\"filter_\\u017fubject\":\"machine.m-2.event\"}",
            "\"config\":{%s,\"filter_subject\":\"machine.m-1.event\"},\"Config\":{\"filter_subject\":\"machine.m-2.event\"}"
    })
    void createRequestWithAKeyInAnotherSpelling_refusedAndOnlyTheOwnSubjectIsDelivered(String configuration)
            throws IOException {
        // setup
        String unclear = consumerName();
        String plain = consumerName();

        // execution
        clientCreatesAndFetches(unclear, configuration);
        clientCreatesAndFetches(plain, "\"config\":{%s,\"filter_subject\":\"machine.m-1.event\"}");

        // verifications
        readUntil(OWN_MESSAGE);
        assertThat(toClient.toString()).contains("Permissions Violation").contains(unclear)
                .doesNotContain(OTHER_MESSAGE);
    }

    @Test
    void createRequestWithAPlainFilter_ownSubjectDelivered() throws IOException {
        // setup
        String plain = consumerName();

        // execution
        clientCreatesAndFetches(plain, "\"config\":{%s,\"filter_subject\":\"machine.m-1.event\"}");

        // verifications
        readUntil(OWN_MESSAGE);
        assertThat(toClient.toString()).contains(OWN_MESSAGE).doesNotContain("Permissions Violation");
    }

    private void clientCreatesAndFetches(String consumer, String configuration) {
        String settings = "\"name\":\"" + consumer + "\",\"ack_policy\":\"none\",\"deliver_policy\":\"all\","
                + "\"mem_storage\":true,\"inactive_threshold\":60000000000";
        String body = "{\"stream_name\":\"" + STREAM + "\"," + configuration.formatted(settings) + "}";
        clientSends(publish("$JS.API.CONSUMER.CREATE." + STREAM + "." + consumer, "_INBOX.create", body));
        clientSends(publish("$JS.API.CONSUMER.MSG.NEXT." + STREAM + "." + consumer, "_INBOX.fetch",
                "{\"batch\":1,\"expires\":1000000000}"));
    }

    private void clientSends(String protocolText) {
        DataBuffer payload = buffers.wrap(protocolText.getBytes(UTF_8));
        fromClient.tryEmitNext(new WebSocketMessage(WebSocketMessage.Type.BINARY, payload)).orThrow();
    }

    private void prepareStream() throws IOException {
        writeToNats("CONNECT {\"verbose\":false,\"headers\":true}\r\nSUB _INBOX.create 1\r\nSUB _INBOX.fetch 2\r\n");
        writeToNats(publish("$JS.API.STREAM.CREATE." + STREAM, "_INBOX.create",
                "{\"name\":\"" + STREAM + "\",\"subjects\":[\"machine.>\"],\"storage\":\"memory\"}"));
        writeToNats(publish("machine.m-2.event", "_INBOX.create", OTHER_MESSAGE));
        writeToNats(publish("machine.m-1.event", "_INBOX.create", OWN_MESSAGE));
        writeToNats("PING\r\n");
        readUntil("PONG");
        toClient.setLength(0);
    }

    private static String publish(String subject, String replySubject, String body) {
        return "PUB " + subject + " " + replySubject + " " + body.length() + "\r\n" + body + "\r\n";
    }

    private void writeToNats(WebSocketMessage message) {
        writeToNats(message.getPayloadAsText());
    }

    private void writeToNats(String protocolText) {
        try {
            nats.getOutputStream().write(protocolText.getBytes(UTF_8));
            nats.getOutputStream().flush();
        } catch (IOException e) {
            throw new IllegalStateException("NATS connection lost", e);
        }
    }

    private void readUntil(String expected) throws IOException {
        Instant deadline = Instant.now().plus(ANSWER_TIMEOUT);
        byte[] chunk = new byte[8192];
        while (!toClient.toString().contains(expected) && Instant.now().isBefore(deadline)) {
            try {
                int count = nats.getInputStream().read(chunk);
                toClient.append(new String(chunk, 0, Math.max(count, 0), UTF_8));
            } catch (SocketTimeoutException nothingYet) {
                Thread.onSpinWait();
            }
        }
        assertThat(toClient.toString()).contains(expected);
    }

    private WebSocketSession clientSession() {
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.receive()).thenReturn(fromClient.asFlux());
        when(session.bufferFactory()).thenReturn(buffers);
        when(session.send(any())).thenAnswer(call -> {
            Publisher<WebSocketMessage> messages = call.getArgument(0);
            return Flux.from(messages).doOnNext(message -> toClient.append(message.getPayloadAsText())).then();
        });
        return session;
    }

    private static WebSocketSession filterInFrontOfNats(WebSocketSession clientSession) {
        ObjectMapper objectMapper = new ObjectMapper();
        NatsSubjectFilterProperties properties = new NatsSubjectFilterProperties();
        properties.setEnabled(true);
        properties.setEnforce(true);
        properties.setDevicePublish(List.of("machine.{id}.>", "$JS.API.CONSUMER.CREATE." + STREAM + ".>",
                "$JS.API.CONSUMER.MSG.NEXT." + STREAM + ".>"));
        JetStreamApiSubjectParser apiSubjects = new JetStreamApiSubjectParser();
        List<NatsCommandValidator> validators = List.of(
                new ConnectCredentialsValidator(new NatsConnectOptionsParser(objectMapper)),
                new SubscribeSubjectValidator(),
                new PublishSubjectValidator(),
                new JetStreamConsumerCreateValidator(apiSubjects, new ConsumerCreateRequestParser(objectMapper),
                        List.of(new SubjectPolicyConsumerAuthorizer())),
                new JetStreamConsumerAccessValidator(apiSubjects));
        NatsClientContextFactory contexts = new NatsClientContextFactory(new RequestJwtClaimsReader(),
                new NatsSubjectPolicyFactory(properties, List.of()));
        NatsClientContext context = contexts.create(exchangeOfTheDevice(), PATH, TENANT_ID, Context.empty());
        NatsCommandAssembler assembler =
                new NatsCommandAssembler(new NatsControlLineParser(), properties.getMaxPayloadBytes());
        NatsRefusalReporter reporter = new NatsRefusalReporter(mock(GatewayTrafficMetrics.class), context);
        return new NatsSubjectFilteringWebSocketSessionDecorator(clientSession, context, properties, assembler,
                new NatsCommandValidationService(validators, properties), reporter);
    }

    private static MockServerWebExchange exchangeOfTheDevice() {
        String unsigned = Jwts.builder()
                .setClaims(Map.of("roles", List.of("AGENT"), "machine_id", "m-1", "tenant_id", TENANT_ID))
                .setExpiration(Date.from(Instant.now().plus(Duration.ofHours(1))))
                .compact();
        MockServerHttpRequest request = MockServerHttpRequest.get(PATH)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + unsigned + "signature")
                .build();
        return MockServerWebExchange.from(request);
    }

    private static String consumerName() {
        return "c-" + UUID.randomUUID();
    }
}
