package com.openframe.sdk.fleetmdm.exception;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class FleetMdmApiExceptionTest {

    @ParameterizedTest
    @ValueSource(ints = {400, 404, 409, 422, 499})
    void isRefusal_clientError_isARefusal(int status) {
        // setup
        FleetMdmApiException failure = new FleetMdmApiException("Lock failed", status, "");

        // execution / verifications
        assertThat(failure.isRefusal()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(ints = {200, 302, 399, 500, 502, 504})
    void isRefusal_notAClientError_isNoRefusal(int status) {
        // setup
        FleetMdmApiException failure = new FleetMdmApiException("Lock failed", status, "");

        // execution / verifications
        assertThat(failure.isRefusal()).isFalse();
    }
}
