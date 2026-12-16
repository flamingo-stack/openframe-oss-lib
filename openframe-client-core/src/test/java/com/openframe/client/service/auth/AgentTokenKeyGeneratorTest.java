package com.openframe.client.service.auth;

import com.nimbusds.jose.jwk.RSAKey;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AgentTokenKeyGeneratorTest {

    private static final int KEY_SIZE = 2048;

    private final AgentTokenKeyGenerator generator = new AgentTokenKeyGenerator();

    @Test
    void generate_always_rsaKeyPairOf2048BitsWithAKeyId() {
        // setup

        // execution
        RSAKey key = generator.generate();

        // verifications
        assertThat(key.isPrivate()).isTrue();
        assertThat(key.size()).isEqualTo(KEY_SIZE);
        assertThat(key.getKeyID()).isNotBlank();
    }

    @Test
    void generate_twice_twoDifferentKeysWithDifferentKeyIds() {
        // setup

        // execution
        RSAKey first = generator.generate();
        RSAKey second = generator.generate();

        // verifications
        assertThat(second.getKeyID()).isNotEqualTo(first.getKeyID());
        assertThat(second.getModulus()).isNotEqualTo(first.getModulus());
    }
}
