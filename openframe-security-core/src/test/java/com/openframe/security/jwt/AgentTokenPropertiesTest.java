package com.openframe.security.jwt;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AgentTokenPropertiesTest {

    private static final String PREFIX = "openframe.security.agent-token";

    @Test
    void defaults_nothingConfigured_sharedKeySignsAndTheDocumentedTimes() {
        // setup
        AgentTokenProperties properties = new AgentTokenProperties();

        // execution
        AgentTokenProperties.Keys keys = properties.getKeys();
        AgentTokenProperties.SigningKey signingKey = properties.getSigningKey();

        // verifications
        assertThat(properties.getSharedKey()).isEqualTo(SharedKeyUse.SIGN);
        assertThat(keys.getCacheTtl()).isEqualTo(Duration.ofMinutes(10));
        assertThat(keys.getUnknownKeyReloadAfter()).isEqualTo(Duration.ofSeconds(30));
        assertThat(keys.getCacheMaxSize()).isEqualTo(10_000L);
        assertThat(keys.getReadTimeout()).isEqualTo(Duration.ofSeconds(2));
        assertThat(signingKey.getCacheTtl()).isEqualTo(Duration.ofMinutes(5));
    }

    @Test
    void bind_everyDocumentedPropertyName_valueTaken() {
        // setup
        Map<String, String> configured = Map.of(
                "openframe.security.agent-token.shared-key", "refuse",
                "openframe.security.agent-token.keys.cache-ttl", "1m",
                "openframe.security.agent-token.keys.unknown-key-reload-after", "7s",
                "openframe.security.agent-token.keys.cache-max-size", "42",
                "openframe.security.agent-token.keys.read-timeout", "300ms",
                "openframe.security.agent-token.signing-key.cache-ttl", "9m");
        MapConfigurationPropertySource source = new MapConfigurationPropertySource(configured);
        Binder binder = new Binder(source);

        // execution
        AgentTokenProperties properties = binder.bind(PREFIX, AgentTokenProperties.class).get();

        // verifications
        assertThat(properties.getSharedKey()).isEqualTo(SharedKeyUse.REFUSE);
        assertThat(properties.getKeys().getCacheTtl()).isEqualTo(Duration.ofMinutes(1));
        assertThat(properties.getKeys().getUnknownKeyReloadAfter()).isEqualTo(Duration.ofSeconds(7));
        assertThat(properties.getKeys().getCacheMaxSize()).isEqualTo(42L);
        assertThat(properties.getKeys().getReadTimeout()).isEqualTo(Duration.ofMillis(300));
        assertThat(properties.getSigningKey().getCacheTtl()).isEqualTo(Duration.ofMinutes(9));
    }
}
