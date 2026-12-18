package com.openframe.core.util;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class ClientIpsTest {

    private static final String SOCKET_ADDRESS = "10.0.0.7";

    @Test
    void of_edgeAddressPresent_returnsTheEdgeAddressTrimmed() {
        // setup

        // execution
        String clientIp = ClientIps.of(" 203.0.113.9 ", SOCKET_ADDRESS);

        // verifications
        assertThat(clientIp).isEqualTo("203.0.113.9");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t"})
    void of_noEdgeAddress_returnsTheSocketAddress(String edgeClientIp) {
        // setup

        // execution
        String clientIp = ClientIps.of(edgeClientIp, SOCKET_ADDRESS);

        // verifications
        assertThat(clientIp).isEqualTo(SOCKET_ADDRESS);
    }
}
