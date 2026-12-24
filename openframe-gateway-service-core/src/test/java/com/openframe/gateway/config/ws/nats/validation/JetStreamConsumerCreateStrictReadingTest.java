package com.openframe.gateway.config.ws.nats.validation;

import com.openframe.gateway.config.ws.nats.ClientConsumerCreateRequests;
import com.openframe.gateway.config.ws.nats.NatsClientContext;
import com.openframe.gateway.config.ws.nats.NatsTestCommands;
import com.openframe.gateway.config.ws.nats.NatsTestContexts;
import com.openframe.gateway.config.ws.nats.jetstream.ConsumerCreateRequest;
import com.openframe.gateway.config.ws.nats.jetstream.ConsumerCreateRequestParser;
import com.openframe.gateway.config.ws.nats.jetstream.JetStreamApiSubjectParser;
import com.openframe.gateway.config.ws.nats.jetstream.StreamConsumerAuthorizer;
import com.openframe.gateway.config.ws.nats.protocol.NatsClientCommand;
import com.openframe.gateway.config.ws.nats.protocol.NatsOperation;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class JetStreamConsumerCreateStrictReadingTest {

    private static final String STREAM = "CHAT_CHUNKS";
    private static final String CREATE_SUBJECT = "$JS.API.CONSUMER.CREATE.CHAT_CHUNKS.c1";

    @Mock private StreamConsumerAuthorizer authorizer;

    private JetStreamConsumerCreateValidator validator;
    private NatsClientContext context;

    @BeforeEach
    void setUp() {
        validator = new JetStreamConsumerCreateValidator(new JetStreamApiSubjectParser(),
                new ConsumerCreateRequestParser(new ObjectMapper()), List.of(authorizer));
        context = NatsTestContexts.device();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"config\":{\"filter_subject\":\"chat.d-1.message\",\"FILTER_SUBJECT\":\"chat.d-2.message\"}}",
            "{\"config\":{\"filter_subject\":\"chat.d-2.message\",\"filter_subject\":\"chat.d-1.message\"}}",
            "{\"config\":{\"deliver_subject\":\"_INBOX.abc\"},\"config\":{\"filter_subject\":\"chat.d-1.message\"}}",
            "{\"config\":{\"filter_subjects\":[\"chat.d-1.message\",5]}}",
            "{\"config\":[]}",
            "[]"
    })
    void validate_requestTheGatewayDoesNotFullyUnderstand_refusedWithoutAskingAndNotRemembered(String body) {
        // setup
        stubEverythingAllowed();
        NatsClientCommand command = NatsTestCommands.publish(CREATE_SUBJECT, body);

        // execution
        NatsValidationResult result = validator.validate(command, context).block();

        // verifications
        assertThat(result).isEqualTo(new NatsValidationResult.Refused(NatsOperation.PUB, CREATE_SUBJECT));
        verify(authorizer, never()).mayConsume(eq(context), any(ConsumerCreateRequest.class));
        assertThat(context.getConsumerRegistry().isOwned(STREAM, "c1")).isFalse();
    }

    @ParameterizedTest
    @MethodSource("clientRequests")
    void validate_requestOfAReleasedClient_allowedAndRemembered(String consumerName, String subject, String body) {
        // setup
        stubEverythingAllowed();
        NatsClientCommand command = NatsTestCommands.publish(subject, body);

        // execution
        NatsValidationResult result = validator.validate(command, context).block();

        // verifications
        assertThat(result).isEqualTo(NatsValidationResult.ALLOWED);
        assertThat(context.getConsumerRegistry().isOwned(STREAM, consumerName)).isTrue();
    }

    private void stubEverythingAllowed() {
        lenient().when(authorizer.supports(STREAM)).thenReturn(true);
        lenient().when(authorizer.mayConsume(eq(context), any(ConsumerCreateRequest.class))).thenReturn(Mono.just(true));
    }

    private static Stream<Arguments> clientRequests() {
        return ClientConsumerCreateRequests.all();
    }
}
