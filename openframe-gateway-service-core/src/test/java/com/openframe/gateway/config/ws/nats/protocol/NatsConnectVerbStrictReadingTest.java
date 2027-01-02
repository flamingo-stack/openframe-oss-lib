package com.openframe.gateway.config.ws.nats.protocol;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class NatsConnectVerbStrictReadingTest {

    private NatsControlLineParser parser;

    @BeforeEach
    void setUp() {
        parser = new NatsControlLineParser();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "CONNECT{\"user\":\"service\"}\r\n",
            "connect{\"user\":\"service\"}\r\n",
            "Connect{\"user\": \"service\"}\r\n",
            "CONNECT\r{\"user\":\"service\"}\r\n",
            "CONNECT\r {\"user\":\"service\"}\r\n"
    })
    void parse_connectNotFollowedByASpaceOrTab_protocolException(String line) {
        // setup
        byte[] raw = line.getBytes(UTF_8);

        // execution
        NatsProtocolException exception = assertThrows(NatsProtocolException.class, () -> parser.parse(raw));

        // verifications
        assertThat(exception.getMessage()).isEqualTo("CONNECT is not followed by a space");
    }

    @ParameterizedTest
    @ValueSource(strings = {"CONNECT {}\r\n", "connect\t{}\r\n", "CONNECT  {}\r\n", "CONNECT\r\n"})
    void parse_connectOnItsOwnOrFollowedByASpaceOrTab_connect(String line) {
        // setup
        byte[] raw = line.getBytes(UTF_8);

        // execution
        NatsControlLine controlLine = parser.parse(raw);

        // verifications
        assertThat(controlLine.getOperation()).isEqualTo(NatsOperation.CONNECT);
    }

    @ParameterizedTest
    @CsvSource({"PING, PING", "+OK, OTHER", "CON, OTHER", "xCONNECT, OTHER"})
    void parse_anotherVerb_readAsBefore(String verb, NatsOperation expected) {
        // setup
        byte[] raw = (verb + "\r\n").getBytes(UTF_8);

        // execution
        NatsControlLine controlLine = parser.parse(raw);

        // verifications
        assertThat(controlLine.getOperation()).isEqualTo(expected);
    }
}
