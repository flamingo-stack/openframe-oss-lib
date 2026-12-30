package com.openframe.access;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.core.OAuth2Error;

import static org.assertj.core.api.Assertions.assertThat;

class AccessRefusedExceptionTest {

    @Test
    void getError_anyRefusal_isInvalidTokenWithoutTheMessage() {
        // setup
        AccessRefusedException refused = new UnknownUserException("user-1");

        // execution
        OAuth2Error error = refused.getError();

        // verifications
        assertThat(error.getErrorCode()).isEqualTo("invalid_token");
        assertThat(error.getDescription()).isNull();
        assertThat(refused).hasMessage("user not found: user-1");
    }
}
