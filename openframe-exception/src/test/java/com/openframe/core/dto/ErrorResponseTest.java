package com.openframe.core.dto;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The builder carries everything the setters do, the refused permission and the refusal's reason included. */
class ErrorResponseTest {

    @Test
    void builder_carriesPermissionAndReason() {
        // execution
        ErrorResponse response = ErrorResponse.builder()
                .code("FORBIDDEN")
                .message("Access denied")
                .permission("DEVICES_MANAGE")
                .reason("SELF")
                .build();

        // verifications
        assertThat(response.getCode()).isEqualTo("FORBIDDEN");
        assertThat(response.getMessage()).isEqualTo("Access denied");
        assertThat(response.getPermission()).isEqualTo("DEVICES_MANAGE");
        assertThat(response.getReason()).isEqualTo("SELF");
    }
}
