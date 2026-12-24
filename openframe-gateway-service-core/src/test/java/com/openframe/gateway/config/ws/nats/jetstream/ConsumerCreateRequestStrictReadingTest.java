package com.openframe.gateway.config.ws.nats.jetstream;

import com.openframe.gateway.config.ws.nats.ClientConsumerCreateRequests;
import com.openframe.gateway.config.ws.nats.protocol.NatsProtocolException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.util.stream.Stream;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ConsumerCreateRequestStrictReadingTest {

    private static final JetStreamApiSubject NAMED_CREATE =
            JetStreamApiSubject.builder().stream("CHAT_CHUNKS").consumerName("c1").build();

    private ConsumerCreateRequestParser parser;

    @BeforeEach
    void setUp() {
        parser = new ConsumerCreateRequestParser(new ObjectMapper());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"config\":{\"filter_subject\":\"chat.d-1.message\",\"FILTER_SUBJECT\":\"chat.d-2.message\"}}",
            "{\"config\":{\"filter_subject\":\"chat.d-1.message\",\"Filter_Subjects\":[\"chat.d-2.message\"]}}",
            "{\"config\":{\"filter_subject\":\"chat.d-1.message\",\"filter_\\u017fubject\":\"chat.d-2.message\"}}",
            "{\"config\":{\"filter_subject\":\"chat.d-1.message\",\"Deliver_Subject\":\"_INBOX.abc\"}}",
            "{\"config\":{\"filter_subject\":\"chat.d-1.message\",\"Durable_Name\":\"c1\"}}",
            "{\"config\":{\"filter_subject\":\"chat.d-1.message\",\"\\u0046ilter_subject\":\"chat.d-2.message\"}}",
            "{\"config\":{\"filter_subject\":\"chat.d-1.message\",\"filter-subject\":\"chat.d-2.message\"}}",
            "{\"config\":{\"filter_subject\":\"chat.d-1.message\",\"\":\"x\"}}",
            "{\"config\":{\"filter_subject\":\"chat.d-1.message\"},\"Config\":{\"filter_subject\":\"chat.d-2.message\"}}",
            "{\"Stream_Name\":\"OTHER_STREAM\",\"config\":{\"filter_subject\":\"chat.d-1.message\"}}"
    })
    void parse_aKeyInAnotherSpelling_ambiguous(String body) {
        // setup
        byte[] bytes = body.getBytes(UTF_8);

        // execution
        ConsumerCreateRequest request = parser.parse(NAMED_CREATE, bytes);

        // verifications
        assertThat(request.getAmbiguity()).contains(ConsumerCreateRequestParser.AMBIGUITY_KEY_SPELLING);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"config\":{\"filter_subject\":\"chat.d-2.message\",\"filter_subject\":\"chat.d-1.message\"}}",
            "{\"config\":{\"filter_subject\":\"chat.d-2.message\",\"filter\\u005fsubject\":\"chat.d-1.message\"}}",
            "{\"config\":{\"deliver_subject\":\"_INBOX.abc\"},\"config\":{\"filter_subject\":\"chat.d-1.message\"}}",
            "{\"stream_name\":\"OTHER_STREAM\",\"stream_name\":\"CHAT_CHUNKS\",\"config\":{\"filter_subject\":\"chat.d-1.message\"}}",
            "{\"config\":{\"filter_subject\":\"chat.d-1.message\",\"metadata\":{\"a\":\"1\",\"a\":\"2\"}}}"
    })
    void parse_aRepeatedKey_ambiguous(String body) {
        // setup
        byte[] bytes = body.getBytes(UTF_8);

        // execution
        ConsumerCreateRequest request = parser.parse(NAMED_CREATE, bytes);

        // verifications
        assertThat(request.getAmbiguity()).contains(ConsumerCreateRequestParser.AMBIGUITY_REPEATED_KEY);
    }

    @ParameterizedTest
    @ValueSource(strings = {"[]", "\"text\"", "5", "null", ""})
    void parse_bodyThatIsNotAnObject_ambiguous(String body) {
        // setup
        byte[] bytes = body.getBytes(UTF_8);

        // execution
        ConsumerCreateRequest request = parser.parse(NAMED_CREATE, bytes);

        // verifications
        assertThat(request.getAmbiguity()).contains(ConsumerCreateRequestParser.AMBIGUITY_NOT_AN_OBJECT);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"config\":[]}",
            "{\"config\":[{\"filter_subject\":\"chat.d-1.message\"}]}",
            "{\"config\":\"chat.d-1.message\"}",
            "{\"config\":null}",
            "{\"stream_name\":\"CHAT_CHUNKS\"}"
    })
    void parse_configMissingOrNotAnObject_ambiguous(String body) {
        // setup
        byte[] bytes = body.getBytes(UTF_8);

        // execution
        ConsumerCreateRequest request = parser.parse(NAMED_CREATE, bytes);

        // verifications
        assertThat(request.getAmbiguity()).contains(ConsumerCreateRequestParser.AMBIGUITY_CONFIG_NOT_AN_OBJECT);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"config\":{\"filter_subject\":5}}",
            "{\"config\":{\"filter_subject\":true}}",
            "{\"config\":{\"filter_subject\":[\"chat.d-1.message\"]}}",
            "{\"config\":{\"filter_subject\":{\"a\":\"chat.d-1.message\"}}}",
            "{\"config\":{\"filter_subject\":\" \"}}",
            "{\"config\":{\"filter_subjects\":\"chat.d-1.message\"}}",
            "{\"config\":{\"filter_subjects\":{\"a\":\"chat.d-1.message\"}}}",
            "{\"config\":{\"filter_subjects\":[\"chat.d-1.message\",5]}}",
            "{\"config\":{\"filter_subjects\":[\"chat.d-1.message\",null]}}",
            "{\"config\":{\"filter_subjects\":[\"chat.d-1.message\",\"\"]}}",
            "{\"config\":{\"filter_subjects\":[\"chat.d-1.message\",\" \"]}}",
            "{\"config\":{\"filter_subject\":\"chat.d-1.message\",\"deliver_subject\":5}}",
            "{\"config\":{\"filter_subject\":\"chat.d-1.message\",\"deliver_subject\":\" \"}}",
            "{\"config\":{\"filter_subject\":\"chat.d-1.message\",\"durable_name\":5}}",
            "{\"config\":{\"filter_subject\":\"chat.d-1.message\",\"durable_name\":\" \"}}",
            "{\"stream_name\":5,\"config\":{\"filter_subject\":\"chat.d-1.message\"}}"
    })
    void parse_aFieldThatDecidesAccessIsNotPlainText_ambiguous(String body) {
        // setup
        byte[] bytes = body.getBytes(UTF_8);

        // execution
        ConsumerCreateRequest request = parser.parse(NAMED_CREATE, bytes);

        // verifications
        assertThat(request.getAmbiguity()).contains(ConsumerCreateRequestParser.AMBIGUITY_UNREADABLE_VALUE);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"stream_name\":null,\"config\":{\"filter_subject\":\"chat.d-1.message\",\"filter_subjects\":null}}",
            "{\"config\":{\"filter_subject\":\"chat.d-1.message\",\"filter_subjects\":[],\"deliver_subject\":null}}",
            "{\"config\":{\"filter_subject\":\"\",\"filter_subjects\":[\"chat.d-1.message\"],\"durable_name\":\"\"}}",
            "{\"config\":{\"filter\\u005fsubject\":\"chat.d-1.message\"}}",
            "{\"config\":{\"filter_subject\":\"chat.d-1.message\",\"metadata\":{\"Opened By\":\"web\"}}}"
    })
    void parse_emptyFieldsEscapedKeyOrFreeMetadata_readAsWritten(String body) {
        // setup
        byte[] bytes = body.getBytes(UTF_8);

        // execution
        ConsumerCreateRequest request = parser.parse(NAMED_CREATE, bytes);

        // verifications
        assertThat(request.isAmbiguous()).isFalse();
        assertThat(request.getFilterSubjects()).containsExactly("chat.d-1.message");
        assertThat(request.getDeliverSubject()).isEmpty();
        assertThat(request.isDurable()).isFalse();
    }

    @Test
    void parse_contentAfterTheObject_protocolExceptionWhateverTheMapperTolerates() {
        // setup
        ObjectMapper tolerant = JsonMapper.builder().disable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
        ConsumerCreateRequestParser parserOnTheTolerantMapper = new ConsumerCreateRequestParser(tolerant);
        byte[] bytes = "{\"config\":{\"filter_subject\":\"chat.d-1.message\"}} {\"config\":{}}".getBytes(UTF_8);

        // execution
        NatsProtocolException exception = assertThrows(NatsProtocolException.class,
                () -> parserOnTheTolerantMapper.parse(NAMED_CREATE, bytes));

        // verifications
        assertThat(exception.getMessage()).contains("JSON");
    }

    @ParameterizedTest
    @MethodSource("clientRequests")
    void parse_requestOfAReleasedClient_understood(String consumerName, String subject, String body) {
        // setup
        JetStreamApiSubject apiSubject = new JetStreamApiSubjectParser().consumerCreateOf(subject).orElseThrow();
        byte[] bytes = body.getBytes(UTF_8);

        // execution
        ConsumerCreateRequest request = parser.parse(apiSubject, bytes);

        // verifications
        assertThat(apiSubject.getConsumerName()).contains(consumerName);
        assertThat(request.isAmbiguous()).isFalse();
        assertThat(request.isDurable()).isFalse();
        assertThat(request.getDeliverSubject()).isEmpty();
        assertThat(request.getFilterSubjects()).containsExactly(ClientConsumerCreateRequests.FILTER_SUBJECT);
    }

    private static Stream<Arguments> clientRequests() {
        return ClientConsumerCreateRequests.all();
    }
}
