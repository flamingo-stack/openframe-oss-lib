package com.openframe.authz.keys.signing;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class KmsSigningClientTest {

    private static final String NOT_CONFIGURED = "Cloud KMS signing is not configured";

    @Test
    void withoutAKeyTemplateEveryKmsCallFailsWithTheMissingSetting() {
        KmsSigningClient kms = KmsSigningClient.UNAVAILABLE;

        assertThatThrownBy(() -> kms.createVersion("k")).isInstanceOf(IllegalStateException.class).hasMessageContaining(NOT_CONFIGURED);
        assertThatThrownBy(() -> kms.publicKeyPem("v")).isInstanceOf(IllegalStateException.class).hasMessageContaining(NOT_CONFIGURED);
        assertThatThrownBy(() -> kms.sign("v", new byte[32])).isInstanceOf(IllegalStateException.class).hasMessageContaining(NOT_CONFIGURED);
        assertThatThrownBy(() -> kms.disableVersion("v")).isInstanceOf(IllegalStateException.class).hasMessageContaining(NOT_CONFIGURED);
    }
}
