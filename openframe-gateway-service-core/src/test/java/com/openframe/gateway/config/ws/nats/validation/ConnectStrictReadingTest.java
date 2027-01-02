package com.openframe.gateway.config.ws.nats.validation;

import com.openframe.gateway.config.ws.nats.ClientConnectLines;
import com.openframe.gateway.config.ws.nats.NatsClientContext;
import com.openframe.gateway.config.ws.nats.NatsSubjectFilterProperties;
import com.openframe.gateway.config.ws.nats.NatsTestCommands;
import com.openframe.gateway.config.ws.nats.NatsTestContexts;
import com.openframe.gateway.config.ws.nats.protocol.NatsClientCommand;
import com.openframe.gateway.config.ws.nats.protocol.NatsConnectOptionsParser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class ConnectStrictReadingTest {

    private NatsCommandValidationService validationService;
    private NatsClientContext context;

    @BeforeEach
    void setUp() {
        ConnectCredentialsValidator validator =
                new ConnectCredentialsValidator(new NatsConnectOptionsParser(new ObjectMapper()));
        validationService = new NatsCommandValidationService(List.of(validator), new NatsSubjectFilterProperties());
        context = NatsTestContexts.device();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "CONNECT {\"user\":\"service\",\"PASS\":\"secret\"}\r\n",
            "CONNECT {\"user\":\"service\",\"pass\":\"secret\",\"pass\":\"\"}\r\n",
            "CONNECT {\"user\":\"service\",\"pass\":5}\r\n",
            "CONNECT []\r\n",
            "CONNECT{\"user\":\"service\",\"pass\":\"secret\"}\r\n",
            "CONNECT\r{\"user\":\"service\",\"pass\":\"secret\"}\r\n"
    })
    void validate_connectTheGatewayDoesNotFullyUnderstand_protocolViolationWithoutTheValue(String line) {
        // setup
        NatsClientCommand command = NatsTestCommands.command(line);

        // execution
        NatsValidationResult result = validationService.validate(command, context).block();

        // verifications
        assertThat(result).isInstanceOf(NatsValidationResult.ProtocolViolation.class);
        assertThat(result.toString()).doesNotContain("secret");
    }

    @ParameterizedTest
    @MethodSource("clientLines")
    void validate_connectOfAReleasedClient_allowed(String line) {
        // setup
        NatsClientCommand command = NatsTestCommands.command(line);

        // execution
        NatsValidationResult result = validationService.validate(command, context).block();

        // verifications
        assertThat(result).isEqualTo(NatsValidationResult.ALLOWED);
    }

    private static Stream<String> clientLines() {
        return ClientConnectLines.all();
    }
}
