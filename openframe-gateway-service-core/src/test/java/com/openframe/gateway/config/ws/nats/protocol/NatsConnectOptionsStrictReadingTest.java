package com.openframe.gateway.config.ws.nats.protocol;

import com.openframe.gateway.config.ws.nats.ClientConnectLines;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.util.Optional;
import java.util.stream.Stream;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class NatsConnectOptionsStrictReadingTest {

    private NatsControlLineParser controlLineParser;
    private NatsConnectOptionsParser parser;

    @BeforeEach
    void setUp() {
        controlLineParser = new NatsControlLineParser();
        parser = new NatsConnectOptionsParser(new ObjectMapper());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"user\":\"service\",\"PASS\":\"secret\"}",
            "{\"user\":\"machine\",\"pass\":\"\",\"Pass\":\"secret\"}",
            "{\"user\":\"service\",\"pa\\u017fs\":\"secret\"}",
            "{\"user\":\"service\",\"\\u0050ass\":\"secret\"}",
            "{\"Auth_Token\":\"t0ken\"}",
            "{\"JWT\":\"eyJ\",\"sig\":null}",
            "{\"NKEY\":\"UA\"}",
            "{\"user\":\"machine\",\"USER\":\"service\",\"pass\":\"\"}",
            "{\"user\":\"machine\",\"pass\":\"\",\"\":\"x\"}"
    })
    void credentialFieldOf_aKeyInAnotherSpelling_protocolExceptionThatNamesTheRule(String options) {
        // setup
        NatsControlLine connect = connect(options);

        // execution
        NatsProtocolException exception =
                assertThrows(NatsProtocolException.class, () -> parser.credentialFieldOf(connect));

        // verifications
        assertThat(exception.getMessage())
                .isEqualTo("a CONNECT option is not lower-case letters, digits and underscores");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"user\":\"service\",\"pass\":\"secret\",\"pass\":\"\"}",
            "{\"user\":\"service\",\"pass\":\"secret\",\"p\\u0061ss\":\"\"}",
            "{\"user\":\"service\",\"user\":\"machine\",\"pass\":\"\"}"
    })
    void credentialFieldOf_aRepeatedKey_protocolExceptionThatNamesTheRule(String options) {
        // setup
        NatsControlLine connect = connect(options);

        // execution
        NatsProtocolException exception =
                assertThrows(NatsProtocolException.class, () -> parser.credentialFieldOf(connect));

        // verifications
        assertThat(exception.getMessage()).isEqualTo("a CONNECT option is repeated");
    }

    @ParameterizedTest
    @ValueSource(strings = {"[]", "[{\"pass\":\"secret\"}]", "\"text\"", "5", "null", ""})
    void credentialFieldOf_optionsThatAreNotAnObject_protocolException(String options) {
        // setup
        NatsControlLine connect = connect(options);

        // execution
        NatsProtocolException exception =
                assertThrows(NatsProtocolException.class, () -> parser.credentialFieldOf(connect));

        // verifications
        assertThat(exception.getMessage()).contains("CONNECT options are not");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"user\":\"service\",\"pass\":5}",
            "{\"user\":\"service\",\"pass\":true}",
            "{\"user\":\"service\",\"pass\":[\"secret\"]}",
            "{\"auth_token\":{\"a\":\"t0ken\"}}"
    })
    void credentialFieldOf_credentialThatIsNotText_protocolExceptionWithoutItsValue(String options) {
        // setup
        NatsControlLine connect = connect(options);

        // execution
        NatsProtocolException exception =
                assertThrows(NatsProtocolException.class, () -> parser.credentialFieldOf(connect));

        // verifications
        assertThat(exception.getMessage()).isEqualTo("a CONNECT credential is not text");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"user\":\"service\",\"pass\":\" \"}",
            "{\"user\":\"service\",\"p\\u0061ss\":\"secret\"}"
    })
    void credentialFieldOf_blankOrEscapedPassword_named(String options) {
        // setup
        NatsControlLine connect = connect(options);

        // execution
        Optional<String> credentialField = parser.credentialFieldOf(connect);

        // verifications
        assertThat(credentialField).contains("pass");
    }

    @Test
    void credentialFieldOf_contentAfterTheObject_protocolExceptionWhateverTheMapperTolerates() {
        // setup
        ObjectMapper tolerant = JsonMapper.builder().disable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
        NatsConnectOptionsParser parserOnTheTolerantMapper = new NatsConnectOptionsParser(tolerant);
        NatsControlLine connect = connect("{\"user\":\"machine\",\"pass\":\"\"} {\"pass\":\"secret\"}");

        // execution
        NatsProtocolException exception = assertThrows(NatsProtocolException.class,
                () -> parserOnTheTolerantMapper.credentialFieldOf(connect));

        // verifications
        assertThat(exception.getMessage()).contains("JSON");
    }

    @ParameterizedTest
    @MethodSource("clientLines")
    void credentialFieldOf_optionsOfAReleasedClient_noCredential(String line) {
        // setup
        NatsControlLine connect = controlLineParser.parse(line.getBytes(UTF_8));

        // execution
        Optional<String> credentialField = parser.credentialFieldOf(connect);

        // verifications
        assertThat(connect.getOperation()).isEqualTo(NatsOperation.CONNECT);
        assertThat(credentialField).isEmpty();
    }

    private NatsControlLine connect(String options) {
        byte[] raw = ("CONNECT " + options + "\r\n").getBytes(UTF_8);
        return controlLineParser.parse(raw);
    }

    private static Stream<String> clientLines() {
        return ClientConnectLines.all();
    }
}
